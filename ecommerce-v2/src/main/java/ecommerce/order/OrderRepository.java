package ecommerce.order;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

public interface OrderRepository extends JpaRepository<Order, Long> {
    /** readOnly => تُقرأ من نسخة القراءة (Read Replica) عند تفعيلها. */
    @Transactional(readOnly = true)
    Page<Order> findByCustomerId(Long customerId, Pageable pageable);
}
