package ecommerce.common;

/** خدمة المستودع متوقفة أو بطيئة (انتهت المهلة) => 503 برسالة واضحة. */
public class InventoryUnavailableException extends RuntimeException {
    public InventoryUnavailableException(String message) { super(message); }
}
