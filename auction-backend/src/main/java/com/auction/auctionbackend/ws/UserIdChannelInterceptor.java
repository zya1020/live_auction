package com.auction.auctionbackend.ws;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;

import java.security.Principal;
import java.util.Map;

/**
 * STOMP inbound channel interceptor that lifts the {@code userId} previously
 * placed into session attributes by {@link WebSocketAuthInterceptor} and binds
 * it to the message as a {@link Principal#getName()} value. Controllers can
 * then resolve the bidder via {@code Principal} or {@code @AuthenticationPrincipal}
 * — the design rule (§7.1 + §8.1) is that <em>userId never comes from the
 * message payload</em>, only from the authenticated session.
 *
 * <p>This class is registered on the client-inbound channel by
 * {@code WebSocketConfig}. Task 2.2 will add a full unit test; for Task 2.1 it
 * ships in skeleton form so the broker channel wiring is ready when bidding
 * lands.
 */
public class UserIdChannelInterceptor implements ChannelInterceptor {

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(message);
        Map<String, Object> attrs = accessor.getSessionAttributes();
        if (attrs == null) {
            return message;
        }
        Object userId = attrs.get(WebSocketAuthInterceptor.ATTR_USER_ID);
        if (userId == null) {
            return message;
        }
        final String name = String.valueOf(userId);
        accessor.setUser(() -> name);
        accessor.setLeaveMutable(true);
        return message;
    }
}
