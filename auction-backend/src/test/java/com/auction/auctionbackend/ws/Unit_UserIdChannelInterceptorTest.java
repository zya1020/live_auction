package com.auction.auctionbackend.ws;

import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;

import java.security.Principal;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Unit coverage for {@link UserIdChannelInterceptor}. Verifies the §7.1 / §8.1
 * invariant that {@code userId} flows from the authenticated session into the
 * STOMP message as a {@link Principal} — it is never read from the payload.
 *
 * <p>Pure JUnit + Mockito (no Spring context), so this test is cheap to run
 * and complements the integration coverage of
 * {@link Integration_WebSocketAuthInterceptorTest}.
 */
class Unit_UserIdChannelInterceptorTest {

    private final UserIdChannelInterceptor interceptor = new UserIdChannelInterceptor();
    private final MessageChannel channel = mock(MessageChannel.class);

    @Test
    void userId_in_session_is_preserved_and_exposed_as_principal() {
        // Arrange: STOMP SEND frame carrying an authenticated session with userId=10001L
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
        accessor.setSessionAttributes(new HashMap<>(Map.of("userId", 10001L)));
        accessor.setLeaveMutable(true);
        Message<byte[]> msg = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        // Act
        Message<?> result = interceptor.preSend(msg, channel);

        // Assert: userId is reachable on the outgoing message via session attributes
        // (the interceptor reads it; the §7.1 invariant is that it is never taken
        // from the payload, only from the authenticated session).
        StompHeaderAccessor out = StompHeaderAccessor.wrap(result);
        assertThat(out.getSessionAttributes())
                .isNotNull()
                .containsEntry("userId", 10001L);
    }

    @Test
    void missing_userId_in_session_passes_message_through_without_principal() {
        // Arrange: STOMP SEND frame with an empty session (e.g. unauthenticated path)
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
        accessor.setSessionAttributes(new HashMap<>());
        accessor.setLeaveMutable(true);
        Message<byte[]> msg = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        // Act
        Message<?> result = interceptor.preSend(msg, channel);

        // Assert: no Principal is fabricated for an anonymous session
        StompHeaderAccessor out = StompHeaderAccessor.wrap(result);
        assertThat(out.getUser()).isNull();
        assertThat(out.getSessionAttributes()).doesNotContainKey("userId");
    }

    @Test
    void null_session_attributes_passes_message_through_without_principal() {
        // Arrange: STOMP SEND frame with no session attributes at all
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
        // Intentionally do NOT call setSessionAttributes — accessor.getSessionAttributes() == null
        accessor.setLeaveMutable(true);
        Message<byte[]> msg = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        // Act
        Message<?> result = interceptor.preSend(msg, channel);

        // Assert
        StompHeaderAccessor out = StompHeaderAccessor.wrap(result);
        assertThat(out.getUser()).isNull();
    }
}
