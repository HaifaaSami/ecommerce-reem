package ecommerce.inventory;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * كل فترة: يعيد محاولة الإرجاعات المعلّقة. الإرجاع في المستودع آمن للتكرار.
 *
 * المتطلب الخامس (مشكلة خفية): المهام المجدولة تعمل في كل نسخة. مع 3 نسخ كانت النسخ الثلاث تقرأ
 * نفس الإرجاعات المعلقة وترسلها للمستودع معاً (عمل مكرر ×3 وحذف متسابق).
 * الحل: كل نسخة "تحجز" صفوفاً بـ FOR UPDATE SKIP LOCKED، فلا تعالج نسختان نفس الإرجاع.
 */
@Component
public class ReleaseRetryJob {

    private static final Logger log = LoggerFactory.getLogger(ReleaseRetryJob.class);

    @PersistenceContext
    private EntityManager em;

    private final GrpcInventoryClient client;
    private final TransactionTemplate tx;

    public ReleaseRetryJob(GrpcInventoryClient client, PlatformTransactionManager txManager) {
        this.client = client;
        this.tx = new TransactionTemplate(txManager);
    }

    @Scheduled(fixedDelayString = "${inventory.release-retry-ms:10000}")
    public void retryPendingReleases() {
        try {
            tx.executeWithoutResult(status -> processBatch());
        } catch (RuntimeException e) {
            log.debug("Pending release retry skipped: {}", e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private void processBatch() {
        List<PendingRelease> batch = em.createNativeQuery(
                        "SELECT * FROM pending_releases ORDER BY created_at LIMIT 50 FOR UPDATE SKIP LOCKED",
                        PendingRelease.class)
                .getResultList();
        for (PendingRelease p : batch) {
            if (!client.tryRelease(p.getReservationId())) {
                return; // المستودع ما زال متوقفاً: نعيد في الدورة القادمة (ما حُذف حتى الآن يُحفظ)
            }
            em.remove(p);
            log.info("Pending release {} done", p.getReservationId());
        }
    }
}
