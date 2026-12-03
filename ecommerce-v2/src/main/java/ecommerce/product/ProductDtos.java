package ecommerce.product;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;

public final class ProductDtos {
    private ProductDtos() {}

    public record ProductRequest(
            @NotBlank @Size(max = 200) String name,
            @Size(max = 2000) String description,
            @NotNull @DecimalMin(value = "0.00", inclusive = false) @Digits(integer = 10, fraction = 2) BigDecimal price,
            @Size(max = 100) String category,
            @Size(max = 500) @Pattern(regexp = "^(https?://.*)?$", message = "imageUrl must be an http(s) URL") String imageUrl) {}

    /** تحديد الكمية المتوفرة في المستودع (إدارة المخزون). */
    public record StockRequest(@NotNull @Min(0) @Max(1_000_000) Integer quantity) {}

    /**
     * availableQuantity/stockStatus تأتي من خدمة المستودع (gRPC):
     * IN_STOCK | OUT_OF_STOCK | UNAVAILABLE (المستودع لا يرد: نعرض المنتج بدون كمية بدل أن نفشل).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ProductResponse(Long id, String name, String description, BigDecimal price,
                                  String category, String imageUrl,
                                  Integer availableQuantity, String stockStatus) {
        public static ProductResponse from(Product p) {
            String image = p.getImageFile() != null
                    ? "/api/v1/products/" + p.getId() + "/image"
                    : p.getImageUrl();
            return new ProductResponse(p.getId(), p.getName(), p.getDescription(), p.getPrice(),
                    p.getCategory(), image, null, null);
        }

        /** quantity == null يعني أن المستودع غير متاح. */
        public ProductResponse withStock(Integer quantity) {
            String status = quantity == null ? "UNAVAILABLE" : quantity > 0 ? "IN_STOCK" : "OUT_OF_STOCK";
            return new ProductResponse(id, name, description, price, category, imageUrl, quantity, status);
        }
    }
}
