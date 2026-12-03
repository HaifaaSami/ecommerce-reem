package ecommerce.realtime;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.messaging.StompSubProtocolErrorHandler;

/**
 * التحديثات اللحظية عبر WebSocket + STOMP.
 *
 *   العميل يتصل بـ ws://host:8080/ws ثم يرسل CONNECT ومعه التوكن (Authorization: Bearer ...)
 *   ثم يشترك (SUBSCRIBE) في إحدى القناتين:
 *     /topic/orders/{id}      صفحة متابعة الطلب: صاحب الطلب أو المسؤول فقط
 *     /topic/admin/orders     لوحة المسؤول: المسؤول فقط
 *   الصلاحيات تُفحص في StompAuthInterceptor قبل قبول أي اشتراك.
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final StompAuthInterceptor auth;
    private final List<String> allowedOrigins;

    public WebSocketConfig(StompAuthInterceptor auth,
                           @Value("${CORS_ALLOWED_ORIGIN_PATTERNS:http://localhost:*,http://127.0.0.1:*}") List<String> allowedOrigins) {
        this.auth = auth;
        this.allowedOrigins = allowedOrigins;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        // نفس الأصول المسموحة في CORS: صفحة من موقع غريب لا تستطيع فتح اتصال
        registry.addEndpoint("/ws").setAllowedOriginPatterns(allowedOrigins.toArray(String[]::new));
        registry.setErrorHandler(new ReadableErrorHandler());
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic");          // الخادم وحده ينشر هنا
        registry.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(auth);                // كل رسالة من العميل تمر بالفحص أولاً
    }

    /**
     * WebSocket يعرّف TaskScheduler خاصاً به، فنعرّف واحداً باسم taskScheduler
     * حتى تبقى مهام @Scheduled (نشر الـ outbox، إرجاع المخزون) على مُجدول مستقل.
     */
    @Bean(name = "taskScheduler")
    public ThreadPoolTaskScheduler taskScheduler() {
        ThreadPoolTaskScheduler s = new ThreadPoolTaskScheduler();
        s.setPoolSize(4);
        s.setThreadNamePrefix("scheduled-");
        return s;
    }

    /** يرسل للعميل سبب الرفض الحقيقي (مثلاً "Not your order") بدل رسالة Spring العامة. */
    static class ReadableErrorHandler extends StompSubProtocolErrorHandler {
        @Override
        public Message<byte[]> handleClientMessageProcessingError(Message<byte[]> clientMessage, Throwable ex) {
            Throwable root = ex;
            while (root.getCause() != null && root.getCause() != root) root = root.getCause();
            StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.ERROR);
            accessor.setMessage(root.getMessage() == null ? "Request rejected" : root.getMessage());
            accessor.setLeaveMutable(true);
            return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
        }
    }
}
