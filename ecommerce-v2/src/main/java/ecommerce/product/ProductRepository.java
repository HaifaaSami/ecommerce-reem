package ecommerce.product;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

public interface ProductRepository extends JpaRepository<Product, Long> {
    /** readOnly => تُقرأ من نسخة القراءة (Read Replica) عند تفعيلها. */
    @Transactional(readOnly = true)
    Page<Product> findByCategoryIgnoreCase(String category, Pageable pageable);
}
