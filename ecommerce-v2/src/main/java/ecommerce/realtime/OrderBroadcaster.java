package ecommerce.realtime;

import ecommerce.messaging.OrderEvent;
import ecommerce.order.OrderStatus;
import java.math.BigDecimal;
import java.time.Instant;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

/**
 * يبث الحدث لمن يتابع عبر WebSocket.
 * كل قناة تأخذ ما تحتاجه فقط: لا بريد إلكتروني ولا بيانات شخصية في الرسائل اللحظية.
 */
@Service
public class OrderBroadcaster {

    /** لصفحة متابعة الطلب (الزبون). */
    public record OrderUpdate(String type, Long orderId, OrderStatus status, OrderStatus previousStatus, Instant at) {}

    /** للوحة المسؤول. */
    public record AdminOrderUpdate(String type, Long orderId, Long customerId, String customerUsername,
                                   OrderStatus status, OrderStatus previousStatus, BigDecimal totalAmount,
                                   int itemCount, Instant createdAt, Instant at) {}

    private final SimpMessagingTemplate ws;

    public OrderBroadcaster(SimpMessagingTemplate ws) { this.ws = ws; }

    public void broadcast(OrderEvent e) {
        ws.convertAndSend(StompAuthInterceptor.ORDER_TOPIC_PREFIX + e.orderId(),
                new OrderUpdate(e.type(), e.orderId(), e.status(), e.previousStatus(), e.occurredAt()));

        int itemCount = e.items() == null ? 0 : e.items().stream().mapToInt(OrderEvent.Item::quantity).sum();
        ws.convertAndSend(StompAuthInterceptor.ADMIN_TOPIC,
                new AdminOrderUpdate(e.type(), e.orderId(), e.customerId(), e.customerUsername(), e.status(),
                        e.previousStatus(), e.totalAmount(), itemCount, e.createdAt(), e.occurredAt()));
    }
}
