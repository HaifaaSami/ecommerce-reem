package ecommerce.observability;

import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.ForwardingClientCall;
import io.grpc.ForwardingClientCallListener;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.Status;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * على كل نداء gRPC لخدمة المستودع:
 *  - يضع معرّف التتبّع في الـ metadata (x-correlation-id) => خدمة المستودع (PHP) تكتبه في سجلها.
 *  - يسجّل سطراً بالنتيجة والزمن.
 *  - مقياس ecommerce_grpc_client_seconds{method,status}: عدد النداءات وزمنها، وكم منها فشل (UNAVAILABLE...)
 *    => تنبيه InventoryServiceErrors عند توقف خدمة المستودع.
 */
public class GrpcObservabilityInterceptor implements ClientInterceptor {

    private static final Logger log = LoggerFactory.getLogger("grpc.client");
    static final Metadata.Key<String> CORRELATION_KEY =
            Metadata.Key.of(CorrelationId.GRPC_KEY, Metadata.ASCII_STRING_MARSHALLER);

    private final MeterRegistry registry;

    public GrpcObservabilityInterceptor(MeterRegistry registry) { this.registry = registry; }

    @Override
    public <Q, R> ClientCall<Q, R> interceptCall(MethodDescriptor<Q, R> method, CallOptions options, Channel next) {
        final String cid = CorrelationId.current();
        final String name = method.getBareMethodName();
        final long start = System.nanoTime();
        return new ForwardingClientCall.SimpleForwardingClientCall<Q, R>(next.newCall(method, options)) {
            @Override
            public void start(Listener<R> listener, Metadata headers) {
                if (cid != null) headers.put(CORRELATION_KEY, cid);
                super.start(new ForwardingClientCallListener.SimpleForwardingClientCallListener<R>(listener) {
                    @Override
                    public void onClose(Status status, Metadata trailers) {
                        long nanos = System.nanoTime() - start;
                        Timer.builder("ecommerce.grpc.client")
                                .description("gRPC calls from the app to the warehouse service")
                                .tag("method", name)
                                .tag("status", status.getCode().name())
                                .register(registry)
                                .record(nanos, TimeUnit.NANOSECONDS);
                        CorrelationId.runWith(cid, () -> {
                            long ms = nanos / 1_000_000;
                            if (status.isOk()) log.info("gRPC {} -> OK ({} ms)", name, ms);
                            else log.warn("gRPC {} -> {} ({} ms): {}", name, status.getCode(), ms, status.getDescription());
                        });
                        super.onClose(status, trailers);
                    }
                }, headers);
            }
        };
    }
}
