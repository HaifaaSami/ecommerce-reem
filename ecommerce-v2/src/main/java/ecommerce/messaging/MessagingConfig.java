package ecommerce.messaging;

import org.springframework.amqp.core.AnonymousQueue;
import org.springframework.amqp.core.Base64UrlNamingStrategy;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * هيكل RabbitMQ (يُنشأ تلقائياً عند أول اتصال، والتطبيق هو المصدر الوحيد لتعريفه):
 *
 *   orders.events (topic exchange, durable)
 *     ├── order.created ──▶ email.order-created            طابور عامل البريد (durable)
 *     │                        │ فشل الإرسال => العامل ينقل الرسالة إلى:
 *     │                        ├──▶ email.order-created.retry   تنتظر 5 ثوانٍ (TTL) ثم تعود تلقائياً للطابور الأصلي
 *     │                        └──▶ email.order-created.dlq     بعد 5 محاولات فاشلة، أو رسالة تالفة (DLQ)
 *     └── order.#       ──▶ realtime.<random>              طابور مؤقت لكل نسخة من التطبيق => WebSocket
 *
 * لماذا تعيش الرسائل إذا توقف العامل؟ الطابور durable، والرسائل persistent (تُكتب على القرص)،
 * والعامل لا يؤكد (ack) الرسالة إلا بعد إرسال البريد فعلاً.
 */
@Configuration
@ConditionalOnProperty(name = "app.messaging.enabled", havingValue = "true")
public class MessagingConfig {

    public static final String EXCHANGE = "orders.events";
    public static final String EMAIL_QUEUE = "email.order-created";
    public static final String EMAIL_RETRY_QUEUE = "email.order-created.retry";
    public static final String EMAIL_DLQ = "email.order-created.dlq";
    public static final int RETRY_DELAY_MS = 5000;

    @Bean
    public TopicExchange ordersExchange() {
        return new TopicExchange(EXCHANGE, true, false);
    }

    @Bean
    public Queue emailQueue() {
        // رسالة يرفضها العامل نهائياً (nack بدون requeue) تذهب تلقائياً إلى الـ DLQ
        return QueueBuilder.durable(EMAIL_QUEUE)
                .deadLetterExchange("")
                .deadLetterRoutingKey(EMAIL_DLQ)
                .build();
    }

    @Bean
    public Queue emailRetryQueue() {
        // لا أحد يستهلك هذا الطابور: الرسالة تنتظر 5 ثوانٍ ثم تنتهي فتعود (dead-letter) إلى الطابور الأصلي
        return QueueBuilder.durable(EMAIL_RETRY_QUEUE)
                .ttl(RETRY_DELAY_MS)
                .deadLetterExchange("")
                .deadLetterRoutingKey(EMAIL_QUEUE)
                .build();
    }

    @Bean
    public Queue emailDeadLetterQueue() {
        return QueueBuilder.durable(EMAIL_DLQ).build();
    }

    @Bean
    public Binding emailBinding(@Qualifier("emailQueue") Queue emailQueue, TopicExchange ordersExchange) {
        return BindingBuilder.bind(emailQueue).to(ordersExchange).with(OrderEventPublisher.RK_CREATED);
    }

    /** طابور مؤقت خاص بهذه النسخة من التطبيق (يُحذف عند إيقافها). كل نسخة تبث لعملائها عبر WebSocket. */
    @Bean
    public AnonymousQueue realtimeQueue() {
        return new AnonymousQueue(new Base64UrlNamingStrategy("realtime."));
    }

    @Bean
    public Binding realtimeBinding(@Qualifier("realtimeQueue") AnonymousQueue realtimeQueue, TopicExchange ordersExchange) {
        return BindingBuilder.bind(realtimeQueue).to(ordersExchange).with("order.#");
    }
}
