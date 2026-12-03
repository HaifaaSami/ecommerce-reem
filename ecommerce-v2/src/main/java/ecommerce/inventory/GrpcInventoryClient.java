package ecommerce.inventory;

import ecommerce.common.InventoryUnavailableException;
import ecommerce.inventory.grpc.GetQuantityRequest;
import ecommerce.inventory.grpc.GetQuantityResponse;
import ecommerce.inventory.grpc.InventoryServiceGrpc;
import ecommerce.inventory.grpc.ReleaseStockRequest;
import ecommerce.inventory.grpc.ReserveStockRequest;
import ecommerce.inventory.grpc.ReserveStockResponse;
import ecommerce.inventory.grpc.SetStockRequest;
import ecommerce.inventory.grpc.StockItem;
import ecommerce.observability.GrpcObservabilityInterceptor;
import io.grpc.ClientInterceptors;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.StatusRuntimeException;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** عميل gRPC لخدمة المستودع. لكل نداء مهلة (deadline) كي لا ينتظر المستخدم بلا نهاية. */
@Component
public class GrpcInventoryClient implements InventoryGateway {

    private static final Logger log = LoggerFactory.getLogger(GrpcInventoryClient.class);
    private static final String UNAVAILABLE_MSG = "Inventory service is not responding, please try again later";

    private final ManagedChannel channel;
    private final InventoryServiceGrpc.InventoryServiceBlockingStub stub;
    private final long timeoutMs;
    private final ReleaseOutbox outbox;

    public GrpcInventoryClient(@Value("${inventory.grpc.host}") String host,
                               @Value("${inventory.grpc.port}") int port,
                               @Value("${inventory.grpc.timeout-ms}") long timeoutMs,
                               ReleaseOutbox outbox, MeterRegistry metrics) {
        this.channel = ManagedChannelBuilder.forAddress(host, port).usePlaintext().build();
        // المتطلب السادس: كل نداء يحمل معرّف التتبّع في الـ metadata، ويُقاس زمنه ونتيجته
        this.stub = InventoryServiceGrpc.newBlockingStub(
                ClientInterceptors.intercept(channel, new GrpcObservabilityInterceptor(metrics)));
        this.timeoutMs = timeoutMs;
        this.outbox = outbox;
    }

    private InventoryServiceGrpc.InventoryServiceBlockingStub withDeadline() {
        return stub.withDeadlineAfter(timeoutMs, TimeUnit.MILLISECONDS);
    }

    @Override
    public Map<Long, Integer> getQuantities(Collection<Long> productIds) {
        if (productIds.isEmpty()) return Map.of();
        try {
            GetQuantityResponse res = withDeadline().getQuantity(
                    GetQuantityRequest.newBuilder().addAllProductIds(productIds).build());
            Map<Long, Integer> out = new HashMap<>();
            res.getQuantitiesList().forEach(q -> out.put(q.getProductId(), q.getQuantity()));
            return out;
        } catch (StatusRuntimeException e) {
            log.warn("GetQuantity failed: {}", e.getStatus());
            throw new InventoryUnavailableException(UNAVAILABLE_MSG);
        }
    }

    @Override
    public ReserveResult reserve(String reservationId, Map<Long, Integer> items) {
        ReserveStockRequest.Builder b = ReserveStockRequest.newBuilder().setReservationId(reservationId);
        items.forEach((pid, qty) -> b.addItems(StockItem.newBuilder().setProductId(pid).setQuantity(qty).build()));
        try {
            ReserveStockResponse r = withDeadline().reserveStock(b.build());
            return new ReserveResult(r.getSuccess(), r.getMessage(),
                    r.getFailedProductId() == 0 ? null : r.getFailedProductId(), r.getAvailable());
        } catch (StatusRuntimeException e) {
            log.warn("ReserveStock failed: {}", e.getStatus());
            // قد يكون الحجز نُفّذ في المستودع والرد ضاع/تأخر: نضعه في طابور الإرجاع (العملية آمنة للتكرار)
            // فيحاول ReleaseRetryJob إرجاعه حتى ينجح، بدون أن ننتظر مهلة ثانية هنا
            queueRelease(reservationId);
            throw new InventoryUnavailableException(UNAVAILABLE_MSG);
        }
    }

    @Override
    public void release(String reservationId) {
        if (reservationId == null) return;
        // إن فشل النداء (المستودع متوقف) لا نخسر الإرجاع: يُحفظ في الطابور ويعاد لاحقاً
        if (!tryRelease(reservationId)) queueRelease(reservationId);
    }

    /** محاولة إرجاع واحدة. true = نجحت. تُستعمل أيضاً من ReleaseRetryJob. */
    boolean tryRelease(String reservationId) {
        try {
            withDeadline().releaseStock(ReleaseStockRequest.newBuilder().setReservationId(reservationId).build());
            return true;
        } catch (StatusRuntimeException e) {
            log.warn("ReleaseStock failed for reservation {}: {}", reservationId, e.getStatus());
            return false;
        }
    }

    private void queueRelease(String reservationId) {
        try {
            outbox.enqueue(reservationId);
            log.warn("Release of reservation {} queued for retry", reservationId);
        } catch (RuntimeException e) {
            log.error("Could not queue release of reservation {}", reservationId, e);
        }
    }

    @Override
    public void setQuantity(long productId, int quantity) {
        try {
            withDeadline().setStock(SetStockRequest.newBuilder().setProductId(productId).setQuantity(quantity).build());
        } catch (StatusRuntimeException e) {
            log.warn("SetStock failed: {}", e.getStatus());
            throw new InventoryUnavailableException(UNAVAILABLE_MSG);
        }
    }

    @PreDestroy
    void shutdown() {
        channel.shutdown();
    }
}
