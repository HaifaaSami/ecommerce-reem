package ecommerce.product;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** الواجهة العامة لوحدة المنتجات: الوحدات الأخرى (الطلبات) تسأل من هنا ولا تقرأ جدول المنتجات. */
@Service
public class ProductCatalog {

    public record ProductInfo(Long id, String name, BigDecimal price) {}

    private final ProductRepository products;

    public ProductCatalog(ProductRepository products) { this.products = products; }

    @Transactional(readOnly = true)
    public Map<Long, ProductInfo> findByIds(Collection<Long> ids) {
        Map<Long, ProductInfo> out = new HashMap<>();
        products.findAllById(ids).forEach(p -> out.put(p.getId(), new ProductInfo(p.getId(), p.getName(), p.getPrice())));
        return out;
    }
}
