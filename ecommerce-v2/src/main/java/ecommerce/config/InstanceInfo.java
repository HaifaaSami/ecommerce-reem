package ecommerce.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * المتطلب الخامس: أي نسخة من التطبيق ردّت؟
 *  - كل رد يحمل الترويسة X-Instance (app1 / app2 / app3) => k6 يعدّ توزيع الطلبات على النسخ.
 *  - GET /api/v1/instance يعرض اسم النسخة وعنوان العميل كما تراه (لإثبات مشكلة IP خلف Nginx وحلها).
 */
public final class InstanceInfo {

    private InstanceInfo() {}

    @Component
    public static class InstanceHeaderFilter extends OncePerRequestFilter {
        private final String instance;

        public InstanceHeaderFilter(@Value("${app.instance-name}") String instance) { this.instance = instance; }

        @Override
        protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                throws ServletException, IOException {
            res.setHeader("X-Instance", instance);
            chain.doFilter(req, res);
        }
    }

    @RestController
    public static class InstanceController {
        private final String instance;

        public InstanceController(@Value("${app.instance-name}") String instance) { this.instance = instance; }

        @GetMapping("/api/v1/instance")
        public Map<String, Object> whoAmI(HttpServletRequest req) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("instance", instance);
            m.put("clientIp", req.getRemoteAddr()); // بعد الإصلاح: IP العميل الحقيقي، قبله: IP الـ Nginx
            return m;
        }
    }
}
