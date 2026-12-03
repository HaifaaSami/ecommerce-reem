package ecommerce.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.filter.ShallowEtagHeaderFilter;

/**
 * ETag لقراءات المنتجات:
 *  1) الخادم يحسب بصمة (hash) لجسم الرد ويرسلها في ترويسة ETag.
 *  2) العميل يعيد إرسالها في If-None-Match في المرة التالية.
 *  3) إن لم يتغير الجسم => 304 Not Modified بدون جسم (توفير الشبكة ووقت التحميل عند العميل).
 *
 * البصمة على الجسم كاملاً (ومنه الكمية)، فأي تغيّر في المنتج أو في مخزونه يغيّر الـ ETag تلقائياً،
 * ولا يمكن أن يحصل العميل على 304 لبيانات تغيّرت. وحساب الجسم رخيص لأنه من Redis.
 */
@Configuration
@ConditionalOnProperty(name = "app.http.etag.enabled", havingValue = "true", matchIfMissing = true)
public class HttpCachingConfig {

    @Bean
    public FilterRegistrationBean<ShallowEtagHeaderFilter> productsEtagFilter() {
        FilterRegistrationBean<ShallowEtagHeaderFilter> reg = new FilterRegistrationBean<>(new ShallowEtagHeaderFilter());
        reg.addUrlPatterns("/api/v1/products", "/api/v1/products/*");
        reg.setName("productsEtagFilter");
        return reg;
    }
}
