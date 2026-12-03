package ecommerce.inventory;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** طابور (Outbox) لإرجاعات المخزون الفاشلة، محفوظ في قاعدة بيانات التطبيق. */
@Service
public class ReleaseOutbox {

    private final PendingReleaseRepository repo;

    public ReleaseOutbox(PendingReleaseRepository repo) { this.repo = repo; }

    /**
     * REQUIRES_NEW: يُحفظ في معاملة مستقلة، فيبقى حتى لو تراجعت معاملة الطلب،
     * ويعمل أيضاً عند استدعائه بعد انتهاء المعاملة (afterCommit / afterCompletion).
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void enqueue(String reservationId) {
        if (!repo.existsById(reservationId)) repo.save(new PendingRelease(reservationId));
    }
}
