package ecommerce.user;

import java.util.Optional;
import org.springframework.stereotype.Service;

/** الواجهة العامة لوحدة المستخدمين: الوحدات الأخرى تسأل من هنا ولا تقرأ جدول المستخدمين. */
@Service
public class UserDirectory {

    private final UserRepository users;

    public UserDirectory(UserRepository users) { this.users = users; }

    public boolean exists(Long userId) { return users.existsById(userId); }

    /** اسم المستخدم وبريده (لأحداث الطلبات). لا يكشف كلمة المرور أو الدور. */
    public record Contact(String username, String email) {}

    public Optional<Contact> contact(Long userId) {
        return users.findById(userId).map(u -> new Contact(u.getUsername(), u.getEmail()));
    }
}
