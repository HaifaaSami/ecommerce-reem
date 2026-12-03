package ecommerce.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * مقاييس خاصة بالتطبيق (فوق ما يعطيه Spring Boot Actuator تلقائياً: عدد الطلبات وزمنها لكل مسار وحالة،
 * الذاكرة، اتصالات قاعدة البيانات...). كلها تظهر في /actuator/prometheus وكل نسخة تُعرف بالوسم app_instance.
 *  - ecommerce_orders_created_total : عدد الطلبات المنشأة
 *  - ecommerce_outbox_pending       : أحداث لم تُنشر بعد في RabbitMQ (يكبر إذا توقف RabbitMQ)
 */
@Component
public class AppMetrics {

    private final Counter ordersCreated;

    public AppMetrics(MeterRegistry registry, DataSource dataSource) {
        this.ordersCreated = Counter.builder("ecommerce.orders.created")
                .description("Orders created")
                .register(registry);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        Gauge.builder("ecommerce.outbox.pending", jdbc, AppMetrics::pendingOutbox)
                .description("Order events saved in the outbox but not yet published to RabbitMQ")
                .register(registry);
    }

    public void orderCreated() { ordersCreated.increment(); }

    private static double pendingOutbox(JdbcTemplate jdbc) {
        try {
            Long n = jdbc.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE published_at IS NULL", Long.class);
            return n == null ? 0 : n;
        } catch (RuntimeException e) {
            return Double.NaN; // القاعدة غير متاحة: لا نكسر صفحة المقاييس
        }
    }
}
