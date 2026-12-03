package ecommerce.observability;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * أول فلتر في التطبيق (قبل Spring Security):
 *  1) يأخذ X-Correlation-Id من Nginx (أو من العميل)، وإن لم يوجد/كان غير آمن ينشئ واحداً جديداً.
 *  2) يضعه في MDC => يظهر تلقائياً في كل سطر سجل أثناء هذا الطلب، ويعيده للعميل في الرد.
 *  3) في النهاية يكتب سطر "access log": الطريقة + المسار + الحالة + الزمن.
 *     المسار فقط بلا query string وبلا ترويسات وبلا جسم => لا كلمات مرور ولا توكنات في السجل.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger("http");

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String cid = CorrelationId.sanitizeOrNew(req.getHeader(CorrelationId.HEADER));
        MDC.put(CorrelationId.MDC_KEY, cid);
        res.setHeader(CorrelationId.HEADER, cid);
        long start = System.nanoTime();
        boolean failed = false;
        try {
            chain.doFilter(req, res);
        } catch (IOException | ServletException | RuntimeException e) {
            failed = true;
            throw e;
        } finally {
            if (!quiet(req.getRequestURI())) {
                long ms = (System.nanoTime() - start) / 1_000_000;
                int status = failed ? 500 : res.getStatus();
                String line = "HTTP " + req.getMethod() + " " + req.getRequestURI() + " -> " + status + " (" + ms + " ms)";
                if (status >= 500) log.error(line); else if (status >= 400) log.warn(line); else log.info(line);
            }
            MDC.clear(); // الخيط يعود لمجمّع Tomcat: لا نترك معرّف هذا الطلب لطلب آخر
        }
    }

    /** فحوص الصحة وجمع المقاييس تتكرر كل بضع ثوانٍ: لا نملأ السجل بها. */
    private static boolean quiet(String uri) {
        return uri.startsWith("/actuator") || uri.equals("/api/v1/instance");
    }
}
