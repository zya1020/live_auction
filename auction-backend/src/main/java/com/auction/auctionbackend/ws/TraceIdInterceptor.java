package com.auction.auctionbackend.ws;

import com.auction.auctionbackend.util.TraceIdUtil;
import org.slf4j.MDC;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;

import java.util.List;
import java.util.Map;

/**
 * STOMP channel interceptor that propagates {@code traceId} into SLF4J MDC for
 * the duration of a single inbound frame (design §11.3, plan Task 5.1).
 *
 * <p>Wire protocol:
 * <ul>
 *   <li><b>CONNECT</b>: client sends native header {@code traceId: <id>} —
 *       either an upstream-generated id from the bidding page, or empty (we
 *       mint one). We push the value into MDC and also stash it in
 *       {@code sessionAttributes} so it survives the next frame.</li>
 *   <li><b>DISCONNECT</b>: clean up MDC so we don't leak between sessions
 *       sharing a thread.</li>
 *   <li>Other frames ({@code SEND}, {@code SUBSCRIBE}, ...): re-populate MDC
 *       from the session attribute so async log lines on a pooled thread
 *       still carry the trace id.</li>
 * </ul>
 *
 * <p>Note: this only touches MDC. The Spring Security / Principal binding is
 * still done by {@link UserIdChannelInterceptor}, which runs as a separate
 * entry in the same channel registration.
 */
public class TraceIdInterceptor implements ChannelInterceptor {

    /** Session-attribute key (kept in sync with the MDC key). */
    public static final String SESSION_ATTR = "traceId";

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(message);
        StompCommand command = accessor.getCommand();
        if (command == null) {
            return message;
        }

        Map<String, Object> attrs = accessor.getSessionAttributes();

        if (command == StompCommand.CONNECT) {
            handleConnect(accessor, attrs);
        } else if (command == StompCommand.DISCONNECT) {
            clear(attrs);
        } else {
            restoreFromSession(attrs);
        }
        return message;
    }

    private void handleConnect(StompHeaderAccessor accessor, Map<String, Object> attrs) {
        List<String> raw = accessor.getNativeHeader(TraceIdUtil.STOMP_HEADER);
        String incoming = (raw == null || raw.isEmpty()) ? null : raw.get(0);
        String id = TraceIdUtil.extract(incoming);
        TraceIdUtil.put(id);
        if (attrs != null) {
            attrs.put(SESSION_ATTR, id);
        }
    }

    private void clear(Map<String, Object> attrs) {
        if (attrs != null) {
            attrs.remove(SESSION_ATTR);
        }
        MDC.remove(TraceIdUtil.KEY);
    }

    private void restoreFromSession(Map<String, Object> attrs) {
        if (attrs == null) {
            return;
        }
        Object id = attrs.get(SESSION_ATTR);
        if (id instanceof String s) {
            MDC.put(TraceIdUtil.KEY, s);
        }
    }
}
