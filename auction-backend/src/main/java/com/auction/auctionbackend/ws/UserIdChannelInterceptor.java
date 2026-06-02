package com.auction.auctionbackend.ws;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;

import java.util.Map;

/**
 * STOMP inbound channel interceptor that lifts the {@code userId} previously
 * placed into session attributes by {@link WebSocketAuthInterceptor} and binds
 * it to the message as a {@link java.security.Principal} name. Controllers can
 * then resolve the bidder via {@code Principal principal} parameter.
 *
 * <p><b>Spring 6 fix:</b> {@code StompHeaderAccessor.wrap(message)} returns a
 * read-only view of the message headers — mutating it (e.g. {@code setUser(...)})
 * does NOT persist back to the underlying message. The correct pattern is:
 * <ol>
 *   <li>{@code accessor.setUser(...)} on the wrapped accessor
 *   <li>Rebuild the {@link Message} via {@link MessageBuilder#createMessage}
 *       using {@code accessor.getMessageHeaders()} as the headers
 * </ol>
 * Otherwise {@code BidController.bid(..., Principal principal)} would receive
 * {@code null}.
 *
 * <p>Design rule (§7.1 + §8.1): <em>userId never comes from the message
 * payload</em>, only from the authenticated session.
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
        return MessageBuilder.createMessage(message.getPayload(), accessor.getMessageHeaders())
            .build();
    }
}
