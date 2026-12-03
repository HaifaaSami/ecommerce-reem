package ecommerce.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import ecommerce.observability.CorrelationId;
import ecommerce.order.Order;
import ecommerce.order.OrderItem;
import ecommerce.order.OrderStatus;
import ecommerce.product.ProductCatalog;
import ecommerce.realtime.OrderBroadcaster;
import ecommerce.user.UserDirectory;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * نقطة واحدة يستدعيها OrderService عند إنشاء طلب أو تغيير حالته.
 *
 * MANDATORY: يجب أن يُستدعى داخل معاملة الطلب نفسها، حتى يُحفظ الحدث مع الطلب أو لا يُحفظ شيء.
 * لا يتصل بـ RabbitMQ هنا أبداً: فقط يكتب صفاً في outbox_events، والرد على المستخدم لا ينتظر شيئاً.
 *
 * إن كان RabbitMQ غير مفعّل (التشغيل المحلي بلا Docker / الاختبارات) نبث التحديث اللحظي مباشرة بعد الحفظ.
 */
@Service
public class OrderEventPublisher {

    public static final String RK_CREATED = "order.created";
    public static final String RK_STATUS_CHANGED = "order.status-changed";

    private final OutboxEventRepository outbox;
    private final UserDirectory users;
    private final ProductCatalog catalog;
    private final ObjectMapper json;
    private final OrderBroadcaster broadcaster;
    private final boolean messagingEnabled;

    public OrderEventPublisher(OutboxEventRepository outbox, UserDirectory users, ProductCatalog catalog,
                               ObjectMapper json, OrderBroadcaster broadcaster,
                               @Value("${app.messaging.enabled:false}") boolean messagingEnabled) {
        this.outbox = outbox;
        this.users = users;
        this.catalog = catalog;
        this.json = json;
        this.broadcaster = broadcaster;
        this.messagingEnabled = messagingEnabled;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void orderCreated(Order order) {
        record(RK_CREATED, build(OrderEvent.ORDER_CREATED, order, null));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void statusChanged(Order order, OrderStatus previous) {
        record(RK_STATUS_CHANGED, build(OrderEvent.ORDER_STATUS_CHANGED, order, previous));
    }

    private void record(String routingKey, OrderEvent event) {
        if (messagingEnabled) {
            outbox.save(new OutboxEvent(event.eventId(), routingKey, toJson(event), CorrelationId.current()));
        } else {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() { broadcaster.broadcast(event); }
            });
        }
    }

    private OrderEvent build(String type, Order o, OrderStatus previous) {
        UserDirectory.Contact contact = users.contact(o.getCustomerId())
                .orElse(new UserDirectory.Contact("user-" + o.getCustomerId(), null));
        Map<Long, ProductCatalog.ProductInfo> products =
                catalog.findByIds(o.getItems().stream().map(OrderItem::getProductId).toList());
        List<OrderEvent.Item> items = o.getItems().stream().map(i -> {
            ProductCatalog.ProductInfo p = products.get(i.getProductId());
            return new OrderEvent.Item(i.getProductId(), p == null ? "Product " + i.getProductId() : p.name(),
                    i.getQuantity(), i.getUnitPrice());
        }).toList();
        return new OrderEvent(UUID.randomUUID().toString(), type, o.getId(), o.getCustomerId(),
                contact.username(), contact.email(), o.getStatus(), previous, o.getTotalAmount(),
                o.getCreatedAt(), Instant.now(), items);
    }

    private String toJson(OrderEvent e) {
        try {
            return json.writeValueAsString(e);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot serialize order event", ex);
        }
    }
}
