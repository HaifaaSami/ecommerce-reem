package ecommerce.realtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import ecommerce.messaging.OrderEvent;
import ecommerce.observability.CorrelationId;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * يستهلك أحداث الطلبات من RabbitMQ (طابور مؤقت خاص بهذه النسخة) ويبثها عبر WebSocket.
 *
 * لماذا عبر RabbitMQ وليس مباشرة من OrderService؟ لو شغّلنا أكثر من نسخة من التطبيق،
 * قد ينشئ الزبون طلبه على النسخة 1 والمسؤول متصل بالنسخة 2. كل نسخة لها طابورها،
 * فالحدث يصل إلى كل النسخ، وكل نسخة تبثه لعملائها.
 */
@Component
@ConditionalOnProperty(name = "app.messaging.enabled", havingValue = "true")
public class RealtimeEventListener {

    private static final Logger log = LoggerFactory.getLogger(RealtimeEventListener.class);

    private final ObjectMapper json;
    private final OrderBroadcaster broadcaster;

    public RealtimeEventListener(ObjectMapper json, OrderBroadcaster broadcaster) {
        this.json = json;
        this.broadcaster = broadcaster;
    }

    @RabbitListener(queues = "#{realtimeQueue.name}")
    public void onOrderEvent(Message message) {
        String cid = message.getMessageProperties().getCorrelationId();
        CorrelationId.runWith(CorrelationId.isSafe(cid) ? cid : null, () -> {
            try {
                OrderEvent event = json.readValue(message.getBody(), OrderEvent.class);
                broadcaster.broadcast(event);
                log.info("WebSocket broadcast {} for order #{}", event.type(), event.orderId());
            } catch (IOException e) {
                // رسالة تالفة: لا نعيدها للطابور (حتى لا تتكرر بلا نهاية)
                log.warn("Ignoring malformed order event {}: {}", message.getMessageProperties().getMessageId(), e.getMessage());
            }
        });
    }
}
