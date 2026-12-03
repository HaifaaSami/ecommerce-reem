package ecommerce.messaging;

import ecommerce.observability.CorrelationId;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * ينقل الأحداث من جدول outbox_events إلى RabbitMQ كل 200ms.
 *
 *  - FOR UPDATE SKIP LOCKED: لو كان هناك أكثر من نسخة من التطبيق، كل نسخة تأخذ صفوفاً مختلفة.
 *  - waitForConfirmsOrDie: لا نعتبر الحدث منشوراً إلا بعد أن يؤكد RabbitMQ أنه استلمه وكتبه.
 *  - إن فشل النشر (RabbitMQ متوقف): تُلغى المعاملة وتبقى الصفوف غير منشورة، ونعيد المحاولة في الدورة التالية.
 *
 * الضمان: "مرة واحدة على الأقل" (at-least-once). قد يتكرر حدث نادراً (انقطاع بعد النشر وقبل الحفظ)،
 * ولذلك عامل البريد يتجاهل أي eventId أرسل له بريداً من قبل.
 */
@Component
@ConditionalOnProperty(name = "app.messaging.enabled", havingValue = "true")
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int BATCH = 100;

    @PersistenceContext
    private EntityManager em;

    private final RabbitTemplate rabbit;
    private final TransactionTemplate tx;
    private final OutboxEventRepository outbox;
    private volatile boolean lastFailed = false;

    public OutboxRelay(RabbitTemplate rabbit, PlatformTransactionManager txManager, OutboxEventRepository outbox) {
        this.rabbit = rabbit;
        this.tx = new TransactionTemplate(txManager);
        this.outbox = outbox;
    }

    @Scheduled(fixedDelayString = "${app.messaging.outbox-poll-ms:200}")
    public void publishPending() {
        try {
            Integer sent = tx.execute(status -> publishBatch());
            if (lastFailed) log.info("RabbitMQ reachable again, outbox publishing resumed");
            lastFailed = false;
            if (sent != null && sent > 0) log.debug("Published {} outbox event(s)", sent);
        } catch (RuntimeException e) {
            if (!lastFailed) {
                log.warn("Cannot publish outbox events (will keep retrying, nothing is lost): {}", e.getMessage());
            }
            lastFailed = true;
        }
    }

    @SuppressWarnings("unchecked")
    private int publishBatch() {
        List<OutboxEvent> batch = em.createNativeQuery(
                        "SELECT * FROM outbox_events WHERE published_at IS NULL ORDER BY id LIMIT " + BATCH
                                + " FOR UPDATE SKIP LOCKED", OutboxEvent.class)
                .getResultList();
        if (batch.isEmpty()) return 0;

        rabbit.invoke(ops -> {
            for (OutboxEvent e : batch) {
                MessageProperties p = new MessageProperties();
                p.setContentType(MessageProperties.CONTENT_TYPE_JSON);
                p.setContentEncoding("UTF-8");
                p.setDeliveryMode(MessageDeliveryMode.PERSISTENT); // تُكتب على قرص RabbitMQ
                p.setMessageId(e.getEventId());
                p.setType(e.getRoutingKey());
                if (e.getCorrelationId() != null) {             // المتطلب السادس: التتبّع يكمل إلى العامل
                    p.setCorrelationId(e.getCorrelationId());
                    p.setHeader(CorrelationId.AMQP_HEADER, e.getCorrelationId());
                }
                ops.send(MessagingConfig.EXCHANGE, e.getRoutingKey(),
                        new Message(e.getPayload().getBytes(StandardCharsets.UTF_8), p));
            }
            ops.waitForConfirmsOrDie(5000);
            return null;
        });

        Instant now = Instant.now();
        batch.forEach(e -> e.markPublished(now)); // يُحفظ عند انتهاء المعاملة
        batch.forEach(e -> CorrelationId.runWith(e.getCorrelationId(), () ->
                log.info("Published {} event {} to RabbitMQ", e.getRoutingKey(), e.getEventId())));
        return batch.size();
    }

    /** كل ساعة: نحذف الأحداث المنشورة منذ أكثر من يوم. */
    @Scheduled(fixedDelay = 3_600_000, initialDelay = 60_000)
    public void cleanup() {
        int n = outbox.deletePublishedBefore(Instant.now().minus(Duration.ofDays(1)));
        if (n > 0) log.info("Outbox cleanup: removed {} published event(s)", n);
    }
}
