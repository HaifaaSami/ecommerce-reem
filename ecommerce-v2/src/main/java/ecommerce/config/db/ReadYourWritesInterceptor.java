package ecommerce.config.db;

import ecommerce.security.AuthUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Set;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * قبل كل طلب:
 *  - طلب كتابة (POST/PUT/PATCH/DELETE) من مستخدم مسجّل => نسجّل أنه "كتب للتو" (قبل الكتابة نفسها،
 *    حتى لا يسبقنا طلب القراءة التالي من نفس المستخدم).
 *  - مستخدم كتب خلال آخر N ثوانٍ => كل قراءاته في هذا الطلب من القاعدة الأساسية.
 * وبعد الطلب ننظف الـ ThreadLocal.
 */
public class ReadYourWritesInterceptor implements HandlerInterceptor {

    private static final Set<String> WRITES = Set.of("POST", "PUT", "PATCH", "DELETE");

    private final RecentWriters writers;

    public ReadYourWritesInterceptor(RecentWriters writers) { this.writers = writers; }

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
        Long uid = currentUserId();
        if (uid == null) return true;
        if (WRITES.contains(req.getMethod())) {
            writers.markWrite(uid);
            DbRoute.primary();
        } else if (writers.wroteRecently(uid)) {
            DbRoute.primary();
            res.setHeader("X-Read-From", "primary (read-your-writes)");
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest req, HttpServletResponse res, Object handler, Exception ex) {
        DbRoute.clear();
    }

    private static Long currentUserId() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        return a != null && a.getPrincipal() instanceof AuthUser u ? u.id() : null;
    }
}
