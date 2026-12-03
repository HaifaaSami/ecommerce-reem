package ecommerce.messaging;

import ecommerce.order.OrderStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * الحدث الذي يُنشر في RabbitMQ عند إنشاء طلب أو تغيّر حالته.
 * يحمل كل ما يحتاجه المستهلكون (عامل البريد، التحديثات اللحظية) حتى لا يضطروا لسؤال قاعدة البيانات.
 *
 * eventId فريد لكل حدث: يستعمله العامل لمنع إرسال نفس البريد مرتين (idempotency).
 */
public record OrderEvent(
        String eventId,
        String type,                 // ORDER_CREATED | ORDER_STATUS_CHANGED
        Long orderId,
        Long customerId,
        String customerUsername,
        String customerEmail,        // قد يكون null (حسابات قديمة بلا بريد) => العامل يستعمل عنواناً احتياطياً
        OrderStatus status,
        OrderStatus previousStatus,  // null عند الإنشاء
        BigDecimal totalAmount,
        Instant createdAt,
        Instant occurredAt,
        List<Item> items) {

    public static final String ORDER_CREATED = "ORDER_CREATED";
    public static final String ORDER_STATUS_CHANGED = "ORDER_STATUS_CHANGED";

    public record Item(Long productId, String productName, int quantity, BigDecimal unitPrice) {}
}
