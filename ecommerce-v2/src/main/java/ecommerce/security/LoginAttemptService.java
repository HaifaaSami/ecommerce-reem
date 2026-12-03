package ecommerce.security;

import ecommerce.common.TooManyRequestsException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * يحدّ عدد محاولات الدخول الفاشلة لكل (مستخدم + IP) ضمن نافذة زمنية.
 *
 * المتطلب الخامس (مشكلة خفية): كان العدّاد في ذاكرة كل نسخة (ConcurrentHashMap).
 * مع 3 نسخ خلف Nginx تتوزع المحاولات عليها، فكل نسخة ترى ثلثها فقط
 * => المهاجم يحصل على 15 محاولة بدل 5. الحل: العدّاد في Redis المشترك بين كل النسخ.
 *
 *   login:fail:{user}|{ip}  INCR  (+ EXPIRE بطول النافذة عند أول فشل)
 *
 * إن تعطل Redis نعود مؤقتاً للعدّاد المحلي (أفضل من إلغاء الحماية).
 * LOGIN_ATTEMPTS_STORE=memory يعيد السلوك القديم (لإثبات المشكلة قبل الإصلاح).
 */
@Service
public class LoginAttemptService {

    private static final Logger log = LoggerFactory.getLogger(LoginAttemptService.class);

    private final int maxAttempts;
    private final Duration window;
    private final StringRedisTemplate redis; // null => العدّاد المحلي
    private final ConcurrentHashMap<String, Deque<Instant>> local = new ConcurrentHashMap<>();

    public LoginAttemptService(@Value("${app.security.login.max-attempts}") int maxAttempts,
                               @Value("${app.security.login.window-seconds}") long windowSeconds,
                               @Value("${app.security.login.store:redis}") String store,
                               @Value("${app.redis.enabled:false}") boolean redisEnabled,
                               ObjectProvider<StringRedisTemplate> redis) {
        this.maxAttempts = maxAttempts;
        this.window = Duration.ofSeconds(windowSeconds);
        this.redis = "redis".equalsIgnoreCase(store) && redisEnabled ? redis.getIfAvailable() : null;
        log.info("Login attempt limiter: {} ({} failures / {}s)",
                this.redis != null ? "shared (Redis)" : "LOCAL memory of this instance", maxAttempts, windowSeconds);
    }

    private static String key(String username, String ip) { return username.toLowerCase() + "|" + ip; }
    private static String redisKey(String k) { return "login:fail:" + k; }

    public void checkAllowed(String username, String ip) {
        String k = key(username, ip);
        if (redis != null) {
            try {
                String v = redis.opsForValue().get(redisKey(k));
                if (v != null && Long.parseLong(v) >= maxAttempts) throw tooMany();
                return;
            } catch (TooManyRequestsException e) {
                throw e;
            } catch (RuntimeException e) {
                log.warn("Redis unavailable for login limiter, using local counter: {}", e.getMessage());
            }
        }
        Deque<Instant> q = local.get(k);
        if (q == null) return;
        synchronized (q) {
            prune(q);
            if (q.size() >= maxAttempts) throw tooMany();
        }
    }

    public void recordFailure(String username, String ip) {
        String k = key(username, ip);
        if (redis != null) {
            try {
                Long n = redis.opsForValue().increment(redisKey(k));
                if (n != null && n == 1L) redis.expire(redisKey(k), window);
                return;
            } catch (RuntimeException e) {
                log.warn("Redis unavailable for login limiter, using local counter: {}", e.getMessage());
            }
        }
        Deque<Instant> q = local.computeIfAbsent(k, x -> new ArrayDeque<>());
        synchronized (q) {
            prune(q);
            q.addLast(Instant.now());
        }
    }

    public void recordSuccess(String username, String ip) {
        String k = key(username, ip);
        local.remove(k);
        if (redis != null) {
            try { redis.delete(redisKey(k)); } catch (RuntimeException ignored) { /* ينتهي بالـ TTL */ }
        }
    }

    private static TooManyRequestsException tooMany() {
        return new TooManyRequestsException("Too many failed login attempts. Try again later.");
    }

    private void prune(Deque<Instant> q) {
        Instant cutoff = Instant.now().minus(window);
        while (!q.isEmpty() && q.peekFirst().isBefore(cutoff)) q.removeFirst();
    }
}
