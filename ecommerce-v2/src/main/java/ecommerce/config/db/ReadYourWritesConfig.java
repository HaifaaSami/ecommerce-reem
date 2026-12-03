package ecommerce.config.db;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** يُسجَّل فقط عند تفعيل نسخة القراءة (بدونها كل شيء من الأساسية أصلاً). */
@Configuration
@ConditionalOnExpression("'${app.datasource.replica.url:}' != ''")
public class ReadYourWritesConfig implements WebMvcConfigurer {

    private final RecentWriters writers;

    public ReadYourWritesConfig(RecentWriters writers) { this.writers = writers; }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new ReadYourWritesInterceptor(writers)).addPathPatterns("/api/**");
    }
}
