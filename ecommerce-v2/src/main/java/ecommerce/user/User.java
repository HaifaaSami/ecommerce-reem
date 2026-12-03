package ecommerce.user;

import jakarta.persistence.*;

@Entity
@Table(name = "users")
public class User {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, nullable = false, length = 50)
    private String username;

    @Column(nullable = false)
    private String password; // BCrypt hash, لا يُعاد أبداً في أي استجابة

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Role role = Role.CUSTOMER;

    /** المتطلب الرابع: عنوان بريد تأكيد الطلب (اختياري؛ الحسابات القديمة بلا بريد). */
    @Column(length = 254)
    private String email;

    protected User() {}

    public User(String username, String password, Role role) {
        this(username, password, role, null);
    }

    public User(String username, String password, Role role, String email) {
        this.username = username;
        this.password = password;
        this.role = role;
        this.email = email;
    }

    public Long getId() { return id; }
    public String getUsername() { return username; }
    public String getPassword() { return password; }
    public Role getRole() { return role; }
    public String getEmail() { return email; }
}
