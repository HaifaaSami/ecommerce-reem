package ecommerce.order;

import ecommerce.common.ConflictException;
import ecommerce.common.NotFoundException;
import ecommerce.inventory.InventoryGateway;
import ecommerce.messaging.OrderEventPublisher;
import ecommerce.notification.NotificationService;
import ecommerce.observability.AppMetrics;
import ecommerce.order.OrderDtos.*;
import ecommerce.product.ProductCatalog;
import ecommerce.security.AuthUser;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private final OrderRepository orders;
    private final ProductCatalog catalog;            // وحدة المنتجات (عبر واجهتها العامة)
    private final NotificationService notifications; // وحدة الإشعارات (عبر واجهتها العامة)
    private final InventoryGateway inventory;        // خدمة المستودع (gRPC)
    private final OrderEventPublisher events;        // المتطلب الرابع: أحداث RabbitMQ (عبر outbox)
    private final AppMetrics metrics;                // المتطلب السادس: عدّاد الطلبات

    public OrderService(OrderRepository orders, ProductCatalog catalog,
                        NotificationService notifications, InventoryGateway inventory,
                        OrderEventPublisher events, AppMetrics metrics) {
        this.metrics = metrics;
        this.orders = orders;
        this.catalog = catalog;
        this.notifications = notifications;
        this.inventory = inventory;
        this.events = events;
    }

    /**
     * 1) نجمع الكميات ونتحقق من وجود المنتجات.
     * 2) نحجز كل الكميات من المستودع بنداء واحد (الكل أو لا شيء). رفض => لا يُنشأ الطلب.
     * 3) نحفظ الطلب. إذا فشل الحفظ (أو التراجع) نُرجع الكمية المحجوزة إلى المستودع.
     */
    @Transactional
    public Order create(AuthUser me, CreateOrderRequest req) {
        Map<Long, Integer> wanted = new LinkedHashMap<>();
        for (ItemRequest it : req.items()) wanted.merge(it.productId(), it.quantity(), Integer::sum);

        Map<Long, ProductCatalog.ProductInfo> info = catalog.findByIds(wanted.keySet());
        List<OrderItem> items = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (Map.Entry<Long, Integer> e : wanted.entrySet()) {
            ProductCatalog.ProductInfo p = info.get(e.getKey());
            if (p == null) throw new NotFoundException("Product " + e.getKey() + " not found");
            items.add(new OrderItem(p.id(), e.getValue(), p.price()));
            total = total.add(p.price().multiply(BigDecimal.valueOf(e.getValue())));
        }

        String reservationId = UUID.randomUUID().toString();
        InventoryGateway.ReserveResult r = inventory.reserve(reservationId, wanted); // 503 إن تعذر الاتصال
        if (!r.success()) {
            Long pid = r.failedProductId();
            String detail = pid == null ? r.message()
                    : "Insufficient stock for product " + pid + " (requested " + wanted.get(pid)
                      + ", available " + r.available() + ")";
            log.warn("Order rejected by warehouse: {}", detail);
            throw new ConflictException(detail);
        }
        releaseStockUnlessCommitted(reservationId); // تعويض عند فشل الحفظ

        Order saved = orders.save(new Order(me.id(), items, total, reservationId));
        orders.flush();
        notifications.notifyUser(me.id(), "Your order #" + saved.getId() + " was received (PENDING).");
        // يُحفظ الحدث في نفس المعاملة، ويُنشر في RabbitMQ بالخلفية: الرد لا ينتظر البريد ولا RabbitMQ
        events.orderCreated(saved);
        metrics.orderCreated();
        log.info("Order #{} created: {} item(s), total {}, reservation {}", saved.getId(), items.size(), total, reservationId);
        return saved;
    }

    /** صاحب الطلب أو المسؤول فقط، غير ذلك => 403. */
    @Transactional(readOnly = true)
    public Order getAuthorized(Long id, AuthUser me) {
        Order o = orders.findById(id).orElseThrow(() -> new NotFoundException("Order " + id + " not found"));
        if (!me.isAdmin() && !o.getCustomerId().equals(me.id())) {
            throw new AccessDeniedException("Not your order");
        }
        return o;
    }

    @Transactional(readOnly = true)
    public Page<Order> mine(AuthUser me, Pageable pageable) {
        return orders.findByCustomerId(me.id(), pageable);
    }

    @Transactional(readOnly = true)
    public Page<Order> all(Pageable pageable) { return orders.findAll(pageable); }

    @Transactional
    public Order changeStatus(Long id, OrderStatus status) {
        Order o = orders.findById(id).orElseThrow(() -> new NotFoundException("Order " + id + " not found"));
        if (o.getStatus() == OrderStatus.DELIVERED || o.getStatus() == OrderStatus.CANCELLED) {
            throw new ConflictException("Order is already " + o.getStatus() + " and can no longer change");
        }
        if (o.getStatus() == status) {
            throw new ConflictException("Order is already " + status);
        }
        OrderStatus previous = o.getStatus();
        o.setStatus(status);
        Order saved = orders.save(o);
        notifications.notifyUser(o.getCustomerId(), "Your order #" + id + " is now " + status + ".");
        events.statusChanged(saved, previous); // => صفحة الزبون ولوحة المسؤول تتحدثان لحظياً
        log.info("Order #{} status {} -> {}", id, previous, status);
        if (status == OrderStatus.CANCELLED) releaseStockAfterCommit(o.getReservationId());
        return saved;
    }

    /** بعد انتهاء المعاملة: إن لم تنجح (rollback) نُرجع الكمية المحجوزة. */
    private void releaseStockUnlessCommitted(String reservationId) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) inventory.release(reservationId);
            }
        });
    }

    /** عند إلغاء الطلب: نُرجع الكمية إلى المستودع بعد نجاح الحفظ. */
    private void releaseStockAfterCommit(String reservationId) {
        if (reservationId == null) return;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() { inventory.release(reservationId); }
        });
    }
}
