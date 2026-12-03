package ecommerce.realtime;

import ecommerce.config.db.DbRoute;
import ecommerce.order.OrderRepository;
import ecommerce.security.AuthUser;
import ecommerce.security.JwtService;
import io.jsonwebtoken.Claims;
import java.security.Principal;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * الصلاحيات على القناتين، تُفحص على مستوى STOMP:
 *
 *  CONNECT    => يجب أن يحمل توكن JWT صالحاً، وإلا يُرفض الاتصال كله.
 *  SUBSCRIBE  => /topic/admin/orders  : المسؤول فقط
 *                /topic/orders/{id}    : صاحب الطلب أو المسؤول فقط
 *                أي وجهة أخرى           : مرفوضة
 *  SEND       => مرفوض دائماً: العملاء يستقبلون فقط، والخادم وحده ينشر.
 *
 * عند الرفض يستقبل العميل إطار ERROR فيه السبب، ويُغلق الاتصال.
 */
@Component
public class StompAuthInterceptor implements ChannelInterceptor {

    public static final String ADMIN_TOPIC = "/topic/admin/orders";
    public static final String ORDER_TOPIC_PREFIX = "/topic/orders/";
    private static final Pattern ORDER_TOPIC = Pattern.compile("^/topic/orders/(\\d{1,18})$");

    private final JwtService jwt;
    private final OrderRepository orders;

    public StompAuthInterceptor(JwtService jwt, OrderRepository orders) {
        this.jwt = jwt;
        this.orders = orders;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor acc = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (acc == null || acc.getCommand() == null) return message;

        switch (acc.getCommand()) {
            case CONNECT, STOMP -> acc.setUser(authenticate(acc));
            case SUBSCRIBE -> authorize(currentUser(acc), acc.getDestination());
            case SEND -> throw new AccessDeniedException("Clients cannot publish messages");
            default -> { }
        }
        return message;
    }

    /** نفس فحص JwtAuthFilter الخاص بالـ REST، لكن التوكن يأتي في ترويسة إطار CONNECT. */
    private Principal authenticate(StompHeaderAccessor acc) {
        String header = acc.getFirstNativeHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            throw new BadCredentialsException("Missing token: send 'Authorization: Bearer <JWT>' in CONNECT");
        }
        Claims c = jwt.parse(header.substring(7));
        if (c == null || c.get("uid") == null || c.get("role") == null) {
            throw new BadCredentialsException("Invalid or expired token");
        }
        AuthUser user = new AuthUser(((Number) c.get("uid")).longValue(), c.getSubject(), String.valueOf(c.get("role")));
        return new UsernamePasswordAuthenticationToken(user, null, user.authorities());
    }

    private AuthUser currentUser(StompHeaderAccessor acc) {
        if (acc.getUser() instanceof UsernamePasswordAuthenticationToken t && t.getPrincipal() instanceof AuthUser u) {
            return u;
        }
        throw new BadCredentialsException("Not authenticated");
    }

    private void authorize(AuthUser user, String destination) {
        if (destination == null) throw new AccessDeniedException("Missing destination");

        if (ADMIN_TOPIC.equals(destination)) {
            if (!user.isAdmin()) throw new AccessDeniedException("Admin channel: ADMIN role required");
            return;
        }

        Matcher m = ORDER_TOPIC.matcher(destination);
        if (m.matches()) {
            if (user.isAdmin()) return;
            long orderId = Long.parseLong(m.group(1));
            // من القاعدة الأساسية: الزبون قد يشترك بعد إنشاء الطلب بمللي ثوانٍ، والنسخة قد لا تكون وصلها الطلب بعد
            boolean owner;
            try (DbRoute.Scope s = DbRoute.primary()) {
                owner = orders.findById(orderId).map(o -> o.getCustomerId().equals(user.id())).orElse(false);
            }
            // نفس الرسالة للطلب غير الموجود ولطلب غيره: لا نكشف وجود طلبات الآخرين
            if (!owner) throw new AccessDeniedException("Not your order");
            return;
        }

        throw new AccessDeniedException("Unknown channel: " + destination);
    }
}
