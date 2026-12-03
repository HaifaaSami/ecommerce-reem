package ecommerce.inventory;

import jakarta.persistence.*;
import java.time.Instant;

/** إرجاع مخزون لم ينجح بعد (المستودع كان متوقفاً). يبقى في قاعدة البيانات حتى ينجح الإرجاع. */
@Entity
@Table(name = "pending_releases")
public class PendingRelease {
    @Id
    @Column(length = 64)
    private String reservationId;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    protected PendingRelease() {}

    public PendingRelease(String reservationId) { this.reservationId = reservationId; }

    public String getReservationId() { return reservationId; }
    public Instant getCreatedAt() { return createdAt; }
}
