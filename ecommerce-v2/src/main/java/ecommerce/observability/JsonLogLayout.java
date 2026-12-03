package ecommerce.observability;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.CoreConstants;
import ch.qos.logback.core.LayoutBase;
import java.time.Instant;
import java.util.Map;

/**
 * المتطلب السادس: كل سطر سجل = كائن JSON واحد في سطر واحد، بنفس الحقول في كل الخدمات:
 *   {"ts":"...","level":"INFO","service":"ecommerce-app","instance":"app2","correlationId":"...","msg":"...", ...}
 * فيمكن البحث والفلترة آلياً (correlationId / service / level) بدل قراءة نص حر.
 * كل نص (الرسالة والاستثناء) يمر على SecretMasker قبل الكتابة.
 */
public class JsonLogLayout extends LayoutBase<ILoggingEvent> {

    private String service = "ecommerce-app";
    private String instance = System.getenv().getOrDefault("INSTANCE_NAME", System.getenv().getOrDefault("HOSTNAME", "local"));

    public void setService(String service) { this.service = service; }
    public void setInstance(String instance) { if (instance != null && !instance.isBlank()) this.instance = instance; }

    @Override
    public String doLayout(ILoggingEvent e) {
        StringBuilder sb = new StringBuilder(256);
        Map<String, String> mdc = e.getMDCPropertyMap();
        sb.append('{');
        field(sb, "ts", Instant.ofEpochMilli(e.getTimeStamp()).toString(), true);
        field(sb, "level", e.getLevel().toString(), false);
        field(sb, "service", service, false);
        field(sb, "instance", instance, false);
        if (mdc != null && mdc.get(CorrelationId.MDC_KEY) != null) field(sb, "correlationId", mdc.get(CorrelationId.MDC_KEY), false);
        field(sb, "msg", SecretMasker.mask(e.getFormattedMessage()), false);
        field(sb, "logger", e.getLoggerName(), false);
        field(sb, "thread", e.getThreadName(), false);
        if (mdc != null && mdc.get(CorrelationId.MDC_USER) != null) field(sb, "user", mdc.get(CorrelationId.MDC_USER), false);
        IThrowableProxy tp = e.getThrowableProxy();
        if (tp != null) {
            field(sb, "error", SecretMasker.mask(tp.getClassName() + ": " + tp.getMessage()), false);
            field(sb, "stack", SecretMasker.mask(ThrowableProxyUtil.asString(tp)), false);
        }
        sb.append('}').append(CoreConstants.LINE_SEPARATOR);
        return sb.toString();
    }

    private static void field(StringBuilder sb, String key, String value, boolean first) {
        if (!first) sb.append(',');
        sb.append('"').append(key).append("\":\"");
        escape(sb, value == null ? "" : value);
        sb.append('"');
    }

    static void escape(StringBuilder sb, String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
    }
}
