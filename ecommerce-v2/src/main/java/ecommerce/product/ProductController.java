package ecommerce.product;

import ecommerce.common.InventoryUnavailableException;
import ecommerce.common.NotFoundException;
import ecommerce.inventory.InventoryGateway;
import ecommerce.product.ProductDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.time.Duration;
import java.util.Collection;
import java.util.Map;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/products")
@Tag(name = "Products")
public class ProductController {

    private final ProductRepository products;
    private final ImageStorageService images;
    private final InventoryGateway inventory;
    private final ProductCache cache;

    public ProductController(ProductRepository products, ImageStorageService images, InventoryGateway inventory,
                             ProductCache cache) {
        this.products = products;
        this.images = images;
        this.inventory = inventory;
        this.cache = cache;
    }

    /**
     * no-cache = "خزّنها لكن اسألني قبل كل استعمال": المتصفح يرسل If-None-Match بالـ ETag،
     * والخادم يرد 304 بلا جسم إن لم يتغير شيء (الكمية جزء من الجسم، فتغيّرها يغيّر الـ ETag).
     */
    private static <T> ResponseEntity<T> revalidate(T body, boolean cacheHit) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noCache())
                .header("X-Cache", cacheHit ? "HIT" : "MISS")
                .body(body);
    }

    /** الكميات من خدمة المستودع، أو null إن كانت متوقفة (نعرض المنتجات بدونها بدل أن نفشل). */
    private Map<Long, Integer> stockOf(Collection<Long> ids) {
        try {
            return inventory.getQuantities(ids);
        } catch (InventoryUnavailableException e) {
            return null;
        }
    }

    @Operation(summary = "List products (public) - paginated, optional ?category= filter, ?page=&size=&sort=")
    @GetMapping
    public ResponseEntity<Page<ProductResponse>> list(@RequestParam(required = false) String category, Pageable pageable) {
        // البيانات الثابتة من Redis (أو القاعدة)، والكمية دائماً حيّة من المستودع
        ProductCache.Result<Page<ProductResponse>> r = cache.page(category, pageable, () ->
                ((category == null || category.isBlank())
                        ? products.findAll(pageable)
                        : products.findByCategoryIgnoreCase(category.trim(), pageable))
                        .map(ProductResponse::from));
        Page<ProductResponse> page = r.value();
        Map<Long, Integer> stock = stockOf(page.getContent().stream().map(ProductResponse::id).toList());
        return revalidate(page.map(p -> p.withStock(stock == null ? null : stock.getOrDefault(p.id(), 0))), r.hit());
    }

    @Operation(summary = "Get one product (public) - includes the available quantity from the warehouse service")
    @GetMapping("/{id}")
    public ResponseEntity<ProductResponse> get(@PathVariable Long id) {
        ProductCache.Result<ProductResponse> r = cache.product(id,
                () -> products.findById(id).map(ProductResponse::from).orElse(null));
        Map<Long, Integer> stock = stockOf(java.util.List.of(id));
        return revalidate(r.value().withStock(stock == null ? null : stock.getOrDefault(id, 0)), r.hit());
    }

    @Operation(summary = "Create product as JSON (ADMIN only). Upload the picture afterwards with PUT /{id}/image")
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ProductResponse> create(@Valid @RequestBody ProductRequest r) {
        Product saved = products.save(new Product(r.name(), r.description(), r.price(), r.category(), r.imageUrl()));
        return created(saved);
    }

    @Operation(summary = "Create product WITH its picture in one request (ADMIN only, multipart: part 'product' = JSON, part 'image' = file)")
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ProductResponse> createWithImage(
            @Valid @RequestPart("product") ProductRequest r,
            @RequestPart(value = "image", required = false) MultipartFile image) {
        Product p = new Product(r.name(), r.description(), r.price(), r.category(), r.imageUrl());
        ImageStorageService.StoredImage stored = null;
        if (image != null && !image.isEmpty()) {
            stored = images.store(image);
            p.setImage(stored.fileName(), stored.contentType());
        }
        try {
            return created(products.save(p));
        } catch (RuntimeException e) {
            if (stored != null) images.delete(stored.fileName());
            throw e;
        }
    }

    @Operation(summary = "Upload / replace the product picture (ADMIN only, multipart: part 'image')")
    @PreAuthorize("hasRole('ADMIN')")
    @PutMapping(value = "/{id}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ProductResponse uploadImage(@PathVariable Long id, @RequestPart("image") MultipartFile image) {
        Product p = products.findById(id).orElseThrow(() -> new NotFoundException("Product " + id + " not found"));
        String oldFile = p.getImageFile();
        ImageStorageService.StoredImage stored = images.store(image);
        p.setImage(stored.fileName(), stored.contentType());
        try {
            Product saved = products.save(p);
            images.delete(oldFile);
            ProductResponse body = ProductResponse.from(saved);
            cache.changed(body);
            return body;
        } catch (RuntimeException e) {
            images.delete(stored.fileName());
            throw e;
        }
    }

    @Operation(summary = "Display the product picture (public)")
    @GetMapping("/{id}/image")
    public ResponseEntity<Resource> image(@PathVariable Long id) {
        Product p = products.findById(id).orElseThrow(() -> new NotFoundException("Product " + id + " not found"));
        if (p.getImageFile() == null) throw new NotFoundException("Product has no uploaded image");
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(p.getImageContentType()))
                .cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePublic())
                .body(images.load(p.getImageFile()));
    }

    @Operation(summary = "Update product (ADMIN only)")
    @PreAuthorize("hasRole('ADMIN')")
    @PutMapping("/{id}")
    public ProductResponse update(@PathVariable Long id, @Valid @RequestBody ProductRequest r) {
        Product p = products.findById(id).orElseThrow(() -> new NotFoundException("Product " + id + " not found"));
        p.update(r.name(), r.description(), r.price(), r.category(), r.imageUrl());
        ProductResponse body = ProductResponse.from(products.save(p));
        cache.changed(body); // يظهر التعديل فوراً لكل الزوار
        return body;
    }

    @Operation(summary = "Set the available stock quantity of a product in the warehouse service (ADMIN only)")
    @PreAuthorize("hasRole('ADMIN')")
    @PutMapping("/{id}/stock")
    public ProductResponse setStock(@PathVariable Long id, @Valid @RequestBody StockRequest r) {
        Product p = products.findById(id).orElseThrow(() -> new NotFoundException("Product " + id + " not found"));
        inventory.setQuantity(id, r.quantity()); // 503 إن كان المستودع لا يرد
        return ProductResponse.from(p).withStock(r.quantity());
    }

    @Operation(summary = "Delete product (ADMIN only)")
    @PreAuthorize("hasRole('ADMIN')")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        Product p = products.findById(id).orElseThrow(() -> new NotFoundException("Product " + id + " not found"));
        String file = p.getImageFile();
        products.delete(p);
        cache.deleted(id);
        images.delete(file);
        try {
            inventory.setQuantity(id, 0); // لا يبقى للمنتج المحذوف مخزون متاح في المستودع (أفضل جهد)
        } catch (InventoryUnavailableException ignored) {
            // المستودع متوقف: حذف المنتج لا يفشل بسببه
        }
        return ResponseEntity.noContent().build();
    }

    private ResponseEntity<ProductResponse> created(Product saved) {
        ProductResponse body = ProductResponse.from(saved);
        cache.changed(body); // منتج جديد => صفحات القوائم القديمة لم تعد صحيحة
        return ResponseEntity.created(URI.create("/api/v1/products/" + saved.getId())).body(body);
    }
}
