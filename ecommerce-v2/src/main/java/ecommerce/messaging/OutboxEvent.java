package ecommerce.messaging;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * Transactional Outbox: الحدث يُكتب في هذا الجدول **في نفس معاملة** حفظ الطلب.
 *  - إن نجحت المعاملة => الطلب والحدث محفوظان معاً.
 *  - إن فشلت => لا طلب ولا حدث.
 * ثم ينشره OutboxRelay إلى RabbitMQ في الخلفية. لو كان RabbitMQ متوقفاً لحظة إنشاء الطلب
 * يبقى الحدث هنا ويُنشر حين يعود، فلا يضيع، والمستخدم لا ينتظر RabbitMQ أبداً.
 */
@Entity
@Table(name = "outbox_events", indexes = @Index(name = "idx_outbox_pending", columnList = "publishedAt, id"))
public class OutboxEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 36, unique = true)
    private String eventId;

    @Column(nullable = false, length = 100)
    private String routingKey;

    @Column(nullable = false, length = 20000)
    private String payload; // JSON

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    private Instant publishedAt; // null = لم يُنشر بعد

    /** المتطلب السادس: معرّف التتبّع لطلب HTTP الذي أنشأ الحدث، يُنقل مع الرسالة إلى RabbitMQ ثم العامل */
    @Column(length = 64)
    private String correlationId;

    protected OutboxEvent() {}

    public OutboxEvent(String eventId, String routingKey, String payload) {
        this.eventId = eventId;
        this.routingKey = routingKey;
        this.payload = payload;
    }

    public OutboxEvent(String eventId, String routingKey, String payload, String correlationId) {
        this(eventId, routingKey, payload);
        this.correlationId = correlationId;
    }

    public Long getId() { return id; }
    public String getEventId() { return eventId; }
    public String getRoutingKey() { return routingKey; }
    public String getPayload() { return payload; }
    public Instant getPublishedAt() { return publishedAt; }
    public String getCorrelationId() { return correlationId; }
    public void markPublished(Instant at) { this.publishedAt = at; }
}
