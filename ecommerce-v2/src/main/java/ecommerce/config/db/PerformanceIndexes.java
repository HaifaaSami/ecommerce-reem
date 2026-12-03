package ecommerce.config.db;

import java.sql.Connection;
import java.util.List;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import java.sql.Statement;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * الفهارس التي أضفناها بعد تحليل الاستعلامات بـ EXPLAIN ANALYZE (انظر docs/perf/explain-*.txt).
 *
 * لماذا هنا وليس في @Index على الكيانات؟
 *  - فهرس upper(category) فهرس على تعبير (expression index)، و JPA لا يدعمه.
 *  - ونريد أن نطفئها بمتغير واحد (DB_PERF_INDEXES=false) لنقيس "قبل التحسين" بنفس الكود.
 *
 * تعمل على PostgreSQL فقط (في اختبارات H2 لا حاجة لها). وتُنفَّذ على القاعدة الأساسية،
 * والنسخة (replica) تأخذها تلقائياً عبر الـ replication.
 */
@Component
public class PerformanceIndexes implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(PerformanceIndexes.class);

    record Idx(String name, String definition, String why) {}

    static final List<Idx> INDEXES = List.of(
            new Idx("idx_order_items_order", "order_items (order_id)",
                    "أصناف الطلب: بدونه كل تحميل لأصناف طلب = Seq Scan على 750 ألف سطر (26ms)"),
            new Idx("idx_orders_customer_created", "orders (customer_id, created_at DESC)",
                    "طلباتي مرتبة بالأحدث: يقرأ أول 10 مباشرة من الفهرس بلا ترتيب"),
            new Idx("idx_orders_created", "orders (created_at DESC)",
                    "المسؤول: كل الطلبات الأحدث أولاً بدل ترتيب 300 ألف طلب (42ms)"),
            new Idx("idx_products_category_upper", "products (upper(category))",
                    "findByCategoryIgnoreCase يولّد upper(category)=upper(?) فلا يستعمل الفهرس العادي على category"));

    private final DataSource dataSource;
    private final boolean enabled;

    public PerformanceIndexes(DataSource dataSource, @Value("${app.perf.db-indexes:true}") boolean enabled) {
        this.dataSource = dataSource;
        this.enabled = enabled;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        try (Connection c = dataSource.getConnection()) {
            if (!"PostgreSQL".equals(c.getMetaData().getDatabaseProductName())) return;
        }
        // المتطلب الخامس: 3 نسخ تقلع معاً كانت تنفّذ CREATE INDEX في نفس اللحظة، فقد يفشل بعضها
        // (duplicate key في كتالوج PostgreSQL) ويُسقط النسخة. الحل: قفل استشاري (advisory lock)
        // على نفس الاتصال، فتنفّذ نسخة واحدة في كل مرة، والباقي يجد الفهارس جاهزة.
        new JdbcTemplate(dataSource).execute((ConnectionCallback<Void>) con -> {
            try (Statement st = con.createStatement()) {
                st.execute("SELECT pg_advisory_lock(727001)");
                try {
                    for (Idx i : INDEXES) {
                        st.execute(enabled
                                ? "CREATE INDEX IF NOT EXISTS " + i.name() + " ON " + i.definition()
                                : "DROP INDEX IF EXISTS " + i.name()); // وضع "قبل التحسين" للقياس فقط
                    }
                    st.execute("ANALYZE orders; ANALYZE order_items; ANALYZE products");
                } finally {
                    st.execute("SELECT pg_advisory_unlock(727001)");
                }
            }
            return null;
        });
        log.info("Performance indexes {}", enabled ? "ensured" : "DROPPED (before-optimization mode)");
    }
}
