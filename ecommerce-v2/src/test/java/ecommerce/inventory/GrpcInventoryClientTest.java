package ecommerce.inventory;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ecommerce.common.InventoryUnavailableException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * يختبر عميل gRPC ضد مستودع "غير موجود" (منفذ مغلق): الإرجاع الفاشل لا يضيع بل يدخل الطابور،
 * وتعذر الاتصال يتحول إلى InventoryUnavailableException (=> 503).
 */
class GrpcInventoryClientTest {

    private ReleaseOutbox outbox;
    private GrpcInventoryClient client;

    @BeforeEach
    void setUp() {
        outbox = mock(ReleaseOutbox.class);
        client = new GrpcInventoryClient("localhost", 1, 500, outbox, new SimpleMeterRegistry()); // لا أحد يسمع على المنفذ 1
    }

    @AfterEach
    void tearDown() { client.shutdown(); }

    @Test
    void failedReleaseGoesToTheRetryQueue() {
        client.release("res-1");
        verify(outbox).enqueue("res-1");
    }

    @Test
    void lostReserveReplyIsQueuedForReleaseAndReturns503() {
        assertThrows(InventoryUnavailableException.class, () -> client.reserve("res-2", Map.of(1L, 1)));
        verify(outbox).enqueue("res-2");
    }

    @Test
    void setQuantityAndGetQuantitiesFailWithUnavailable() {
        assertThrows(InventoryUnavailableException.class, () -> client.setQuantity(1L, 5));
        assertThrows(InventoryUnavailableException.class, () -> client.getQuantities(java.util.List.of(1L)));
    }
}
