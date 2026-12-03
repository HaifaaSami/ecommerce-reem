package ecommerce.notification;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

public interface NotificationRepository extends JpaRepository<Notification, Long> {
    /** readOnly => تُقرأ من نسخة القراءة (Read Replica) عند تفعيلها. */
    @Transactional(readOnly = true)
    Page<Notification> findByUserId(Long userId, Pageable pageable);
}
