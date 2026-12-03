package ecommerce.inventory;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PendingReleaseRepository extends JpaRepository<PendingRelease, String> {
    List<PendingRelease> findTop50ByOrderByCreatedAtAsc();
}
