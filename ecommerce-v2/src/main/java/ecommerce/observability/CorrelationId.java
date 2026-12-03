package ecommerce.observability;

import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;

/**
 * معرّف التتبّع (Correlation ID): رقم واحد يرافق الطلب في كل مكان يمر به:
 *   Nginx -> التطبيق (أي نسخة) -> خدمة المستودع (gRPC metadata) -> RabbitMQ (خاصية الرسالة) -> عامل البريد
 * فنستطيع جمع كل سطور السجل لطلب واحد بالبحث عن هذا الرقم.
 */
public final class CorrelationId {

    private CorrelationId() {}

    public static final String HEADER = "X-Correlation-Id";     // ترويسة HTTP
    public static final String GRPC_KEY = "x-correlation-id";   // gRPC metadata (أحرف صغيرة إلزامياً)
    public static final String AMQP_HEADER = "x-correlation-id"; // ترويسة رسالة RabbitMQ (إضافة لـ correlationId)
    public static final String MDC_KEY = "correlationId";        // يضيفه JsonLogLayout لكل سطر سجل
    public static final String MDC_USER = "user";

    /** نقبل المعرّف القادم من الخارج فقط إن كان بشكل آمن (لا حقن أسطر أو نصوص طويلة في السجلات). */
    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9._-]{8,64}");

    public static String sanitizeOrNew(String incoming) {
        return incoming != null && SAFE.matcher(incoming).matches() ? incoming : UUID.randomUUID().toString();
    }

    public static boolean isSafe(String s) { return s != null && SAFE.matcher(s).matches(); }

    public static String current() { return MDC.get(MDC_KEY); }

    /** يشغّل كوداً مع معرّف تتبّع معيّن (للخيوط الخلفية: OutboxRelay، مستمع RabbitMQ) ثم يعيد القديم. */
    public static void runWith(String cid, Runnable r) {
        String previous = MDC.get(MDC_KEY);
        if (cid != null) MDC.put(MDC_KEY, cid); else MDC.remove(MDC_KEY);
        try {
            r.run();
        } finally {
            if (previous != null) MDC.put(MDC_KEY, previous); else MDC.remove(MDC_KEY);
        }
    }
}
