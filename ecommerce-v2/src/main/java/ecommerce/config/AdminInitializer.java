package ecommerce.config;

import ecommerce.user.Role;
import ecommerce.user.User;
import ecommerce.user.UserRepository;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;

/** ينشئ حساب المسؤول عند أول تشغيل (التسجيل العام لا يمنح صلاحية ADMIN أبداً). */
@Configuration
public class AdminInitializer {
    @Bean
    CommandLineRunner seedAdmin(UserRepository users, PasswordEncoder encoder,
                                @Value("${app.admin.username}") String username,
                                @Value("${app.admin.password}") String password) {
        return args -> {
            if (users.existsByUsername(username)) return;
            try {
                users.save(new User(username, encoder.encode(password), Role.ADMIN));
            } catch (DataIntegrityViolationException e) {
                // المتطلب الخامس: 3 نسخ تقلع معاً على قاعدة جديدة => كلها ترى "لا يوجد admin" وتحاول إنشاءه.
                // واحدة تنجح والباقي يصطدم بقيد username الفريد. قبل الإصلاح كان هذا الخطأ يُسقط النسخة عند الإقلاع.
                LoggerFactory.getLogger(AdminInitializer.class).info("Admin already created by another instance");
            }
        };
    }
}
