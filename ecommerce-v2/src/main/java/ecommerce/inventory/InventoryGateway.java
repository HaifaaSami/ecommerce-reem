package ecommerce.inventory;

import java.util.Collection;
import java.util.Map;

/**
 * الواجهة الوحيدة التي يراها باقي التطبيق للتعامل مع المخزون.
 * التنفيذ الحقيقي يتكلم gRPC مع خدمة المستودع (Laravel)، ولا أحد يقرأ قاعدة بيانات المستودع.
 */
public interface InventoryGateway {

    record ReserveResult(boolean success, String message, Long failedProductId, int available) {}

    /** كمية كل منتج. يرمي InventoryUnavailableException إن كانت الخدمة متوقفة/بطيئة. */
    Map<Long, Integer> getQuantities(Collection<Long> productIds);

    /** حجز كل الأصناف دفعة واحدة (الكل أو لا شيء). يرمي InventoryUnavailableException عند تعذر الاتصال. */
    ReserveResult reserve(String reservationId, Map<Long, Integer> items);

    /** إرجاع ما حُجز. "أفضل جهد": لا يرمي استثناء، والعملية آمنة للتكرار. */
    void release(String reservationId);

    /** تحديد الكمية المتوفرة لمنتج (إدارة المخزون). يرمي InventoryUnavailableException عند تعذر الاتصال. */
    void setQuantity(long productId, int quantity);
}
