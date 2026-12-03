package ecommerce.product;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import ecommerce.common.NotFoundException;
import ecommerce.config.db.DbRoute;
import ecommerce.product.ProductDtos.ProductResponse;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * التخزين المؤقت للمنتجات في Redis.
 *
 * ما نخزّنه (يُقرأ كثيراً ويتغير نادراً، وهو عام لكل الزوار):
 *   product:{id}                                   بيانات المنتج (الاسم، السعر، الوصف، الصورة)  TTL 10 دقائق
 *   products:list:v{ver}:{cat}:{page}:{size}:{sort}  صفحات قائمة المنتجات                       TTL 60 ثانية
 *
 * ما لا نخزّنه أبداً:
 *   - الكمية المتوفرة (تتغير مع كل طلب، وعرض كمية قديمة يضلل الزبون) => تُسأل خدمة المستودع في كل مرة.
 *   - السعر وقت إنشاء الطلب => OrderService يقرأه من القاعدة مباشرة (ProductCatalog) وليس من هنا.
 *   - الطلبات، الإشعارات، بيانات المستخدمين، التوكنات: خاصة بكل مستخدم أو حساسة.
 *
 * سياسة الحذف عند التعديل:
 *   - تعديل/صورة: نكتب النسخة الجديدة فوراً فوق القديمة (write-through) => تظهر فوراً.
 *   - حذف: نضع علامة "محذوف" (tombstone) بدل الحذف، حتى لا يعيد قارئ متأخر النسخة القديمة.
 *   - القوائم: نزيد رقم الإصدار products:list:ver فتصبح كل الصفحات القديمة غير مستعملة
 *     (تنتهي وحدها بالـ TTL) بدون KEYS/SCAN على Redis.
 *   - القارئ يملأ الكاش بـ SET NX فقط (لا يكتب فوق قيمة موجودة) ويقرأ من القاعدة الأساسية لا من النسخة،
 *     فلا يمكن أن يعيد بيانات قديمة إلى الكاش بعد التعديل.
 *
 * Redis لا يرد؟ نكمل من القاعدة مباشرة (الكاش تحسين وليس شرطاً للعمل).
 */
@Component
public class ProductCache {

    public record Result<T>(T value, boolean hit) {}

    public record CachedPage(List<ProductResponse> content, long total) {}

    private static final Logger log = LoggerFactory.getLogger(ProductCache.class);
    private static final String DELETED = "__deleted__";
    private static final String LIST_VERSION = "products:list:ver";

    private final StringRedisTemplate redis; // null => الكاش مطفأ
    private final ObjectMapper json;
    private final Duration productTtl;
    private final Duration listTtl;
    private final int maxCachedPage;

    public ProductCache(ObjectProvider<StringRedisTemplate> redis, ObjectMapper json,
                        @Value("${app.cache.enabled:false}") boolean enabled,
                        @Value("${app.cache.product-ttl-seconds:600}") long productTtl,
                        @Value("${app.cache.list-ttl-seconds:60}") long listTtl,
                        @Value("${app.cache.max-cached-page:20}") int maxCachedPage) {
        this.redis = enabled ? redis.getIfAvailable() : null;
        this.json = json;
        this.productTtl = Duration.ofSeconds(productTtl);
        this.listTtl = Duration.ofSeconds(listTtl);
        this.maxCachedPage = maxCachedPage;
    }

    public boolean enabled() { return redis != null; }

    // ------------------------------------------------------------------ القراءة

    /** المنتج بدون الكمية. loader يعيد null إن لم يوجد المنتج. */
    public Result<ProductResponse> product(Long id, Supplier<ProductResponse> loader) {
        if (redis == null) return new Result<>(require(id, loader.get()), false);
        String key = productKey(id);
        String cached = get(key);
        if (DELETED.equals(cached)) throw notFound(id);
        if (cached != null) {
            ProductResponse p = read(cached, ProductResponse.class);
            if (p != null) return new Result<>(p, true);
        }
        ProductResponse fresh;
        try (DbRoute.Scope s = DbRoute.primary()) { // نملأ الكاش من الأساسية فقط
            fresh = require(id, loader.get());
        }
        setIfAbsent(key, write(fresh), productTtl);
        return new Result<>(fresh, false);
    }

    /** صفحة من القائمة بدون الكميات. */
    public Result<Page<ProductResponse>> page(String category, Pageable pageable, Supplier<Page<ProductResponse>> loader) {
        if (redis == null || pageable.getPageNumber() >= maxCachedPage) return new Result<>(loader.get(), false);
        String version = get(LIST_VERSION); // نقرأ الإصدار قبل القاعدة (مهم لصحة الإبطال)
        String key = "products:list:v" + (version == null ? "0" : version)
                + ":" + (category == null || category.isBlank() ? "*" : category.trim().toUpperCase(Locale.ROOT))
                + ":" + pageable.getPageNumber() + ":" + pageable.getPageSize()
                + ":" + pageable.getSort().toString().replace(' ', '_');
        String cached = get(key);
        if (cached != null) {
            CachedPage cp = read(cached, CachedPage.class);
            if (cp != null) return new Result<>(new PageImpl<>(cp.content(), pageable, cp.total()), true);
        }
        Page<ProductResponse> fresh;
        try (DbRoute.Scope s = DbRoute.primary()) {
            fresh = loader.get();
        }
        setIfAbsent(key, write(new CachedPage(fresh.getContent(), fresh.getTotalElements())), listTtl);
        return new Result<>(fresh, false);
    }

    // ------------------------------------------------------------------ الإبطال عند التعديل

    /** بعد إنشاء/تعديل منتج (بعد نجاح الحفظ). */
    public void changed(ProductResponse fresh) {
        if (redis == null) return;
        try {
            redis.opsForValue().set(productKey(fresh.id()), write(fresh), productTtl);
            redis.opsForValue().increment(LIST_VERSION);
        } catch (RuntimeException e) {
            evictAfterFailure(fresh.id(), e);
        }
    }

    /** بعد حذف منتج. */
    public void deleted(Long id) {
        if (redis == null) return;
        try {
            redis.opsForValue().set(productKey(id), DELETED, productTtl);
            redis.opsForValue().increment(LIST_VERSION);
        } catch (RuntimeException e) {
            evictAfterFailure(id, e);
        }
    }

    // ------------------------------------------------------------------ أدوات

    private static String productKey(Long id) { return "product:" + id; }

    private static NotFoundException notFound(Long id) { return new NotFoundException("Product " + id + " not found"); }

    private static ProductResponse require(Long id, ProductResponse p) {
        if (p == null) throw notFound(id);
        return p;
    }

    private String get(String key) {
        try {
            return redis.opsForValue().get(key);
        } catch (RuntimeException e) {
            log.debug("Redis GET failed ({}), reading from DB", e.getMessage());
            return null;
        }
    }

    private void setIfAbsent(String key, String value, Duration ttl) {
        if (value == null) return;
        try {
            redis.opsForValue().setIfAbsent(key, value, ttl);
        } catch (RuntimeException e) {
            log.debug("Redis SET failed: {}", e.getMessage());
        }
    }

    /** فشلت الكتابة في Redis أثناء التعديل: نحاول الحذف على الأقل. */
    private void evictAfterFailure(Long id, RuntimeException cause) {
        log.warn("Could not update product cache for {}: {}", id, cause.getMessage());
        try {
            redis.delete(productKey(id));
            redis.opsForValue().increment(LIST_VERSION);
        } catch (RuntimeException ignored) {
            // Redis متوقف كلياً: أقصى عمر لأي قيمة قديمة هو الـ TTL
        }
    }

    private String write(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private <T> T read(String s, Class<T> type) {
        try {
            return json.readValue(s, type);
        } catch (JsonProcessingException e) {
            return null; // قيمة تالفة/بصيغة قديمة: نعاملها كأنها غير موجودة
        }
    }
}
