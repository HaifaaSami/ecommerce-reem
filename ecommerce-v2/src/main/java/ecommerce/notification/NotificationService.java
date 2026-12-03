package ecommerce.notification;

import org.springframework.stereotype.Service;

/** الواجهة العامة لوحدة الإشعارات: الوحدات الأخرى ترسل إشعاراً من هنا ولا تكتب في جدولها. */
@Service
public class NotificationService {

    private final NotificationRepository notifications;

    public NotificationService(NotificationRepository notifications) { this.notifications = notifications; }

    public void notifyUser(Long userId, String message) {
        notifications.save(new Notification(userId, message));
    }
}
