package ecommerce.config.db;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * "اقرأ ما كتبته" (read-your-writes): من كتب شيئاً خلال آخر N ثوانٍ تُقرأ طلباته من الأساسية،
 * لأن النسخة قد تتأخر بضع مللي ثوانٍ عن الأساسية.
 *
 * التخزين في Redis (مفتاح بمدة صلاحية) حتى يعمل الأمر مع أكثر من نسخة من التطبيق.
 * إن كان Redis معطلاً أو لا يرد: نعتبر المستخدم "كتب للتو" فنقرأ من الأساسية (الأمان قبل السرعة).
 */
@Component
public class RecentWriters {

    private static final Logger log = LoggerFactory.getLogger(RecentWriters.class);

    private final Duration window;
    private final StringRedisTemplate redis;                       // null إن كان Redis غير مفعّل
    private final Map<Long, Long> local = new ConcurrentHashMap<>(); // بديل في الذاكرة

    public RecentWriters(@Value("${app.read-your-writes.window-seconds:5}") long windowSeconds,
                         @Value("${app.redis.enabled:false}") boolean redisEnabled,
                         ObjectProvider<StringRedisTemplate> redis) {
        this.window = Duration.ofSeconds(windowSeconds);
        this.redis = redisEnabled ? redis.getIfAvailable() : null;
    }

    public void markWrite(long userId) {
        if (redis != null) {
            try {
                redis.opsForValue().set(key(userId), "1", window);
                return;
            } catch (RuntimeException e) {
                log.warn("Redis unavailable for read-your-writes, using local memory: {}", e.getMessage());
            }
        }
        local.put(userId, System.currentTimeMillis() + window.toMillis());
    }

    public boolean wroteRecently(long userId) {
        Long until = local.get(userId);
        if (until != null) {
            if (until > System.currentTimeMillis()) return true;
            local.remove(userId, until);
        }
        if (redis == null) return false;
        try {
            return Boolean.TRUE.equals(redis.hasKey(key(userId)));
        } catch (RuntimeException e) {
            return true; // لا نعرف => الأساسية
        }
    }

    private static String key(long userId) { return "ryw:user:" + userId; }
}
