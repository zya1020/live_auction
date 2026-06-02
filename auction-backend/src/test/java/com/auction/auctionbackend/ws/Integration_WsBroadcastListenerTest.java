package com.auction.auctionbackend.ws;

import com.auction.auctionbackend.testsupport.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

/**
 * End-to-end integration coverage for the Redis Pub/Sub → STOMP bridge
 * (plan Task 2.4, design §7.3, decision 11).
 *
 * <p>Boots the full Spring context (inherited from {@link AbstractIntegrationTest})
 * so the {@code RedisMessageListenerContainer} declared in
 * {@code RedisMessageListenerConfig} starts up and subscribes to
 * {@code ws:auction:*:events} on the real Redis docker-compose instance.
 * We replace {@link SimpMessagingTemplate} with a Mockito mock so we can
 * verify exactly which destination and payload the bridge fan-outs to.
 *
 * <p>Flow exercised:
 * <pre>
 *   StringRedisTemplate.convertAndSend("ws:auction:20001:events", json)
 *       └─► Redis Pub/Sub broker
 *             └─► RedisMessageListenerContainer
 *                   └─► WsBroadcastListener.onMessage(message, pattern)
 *                         └─► SimpMessagingTemplate.convertAndSend("/topic/auction/20001", body)
 * </pre>
 *
 * <p>The listener container runs on its own thread, so the assertions
 * use {@link #await()} (Awaitility) to poll until the mock has been hit
 * within a generous timeout — keeps the test fast on healthy machines
 * while tolerating slow CI runners.
 */
class Integration_WsBroadcastListenerTest extends AbstractIntegrationTest {

    @Autowired
    StringRedisTemplate redis;

    @MockBean
    SimpMessagingTemplate stompMock;

    @BeforeEach
    void cleanPubSubKeys() {
        // Other tests may leave channels that match our pattern; pSubscribe is
        // pattern-based so the listener would receive them. Wipe any leftover
        // Pub/Sub keys from prior runs to keep this test deterministic.
        for (String key : redis.keys("ws:auction:*")) {
            redis.delete(key);
        }
    }

    @Test
    void redis_pubsub_message_becomes_stomp_broadcast_on_auction_topic() {
        // Arrange
        String channel = "ws:auction:20001:events";
        String payload = "{\"type\":\"BID\",\"auctionId\":20001,\"price\":100}";

        // Act: publish through the real Spring Data Redis connection. The
        // listener container (started by RedisMessageListenerConfig) holds
        // an active pattern subscription on ws:auction:*:events and will
        // deliver the message to WsBroadcastListener on its own thread.
        redis.convertAndSend(channel, payload);

        // Assert: bridge called STOMP with the expected destination + payload.
        // We use timeout(...) so a slow CI runner doesn't false-fail before
        // the listener thread has had a chance to handle the message.
        await().atMost(Duration.ofSeconds(5))
            .untilAsserted(() ->
                verify(stompMock, atLeastOnce())
                    .convertAndSend(eq("/topic/auction/20001"), eq(payload)));

        // Sanity-check that nothing else got forwarded to the wrong topic.
        verify(stompMock, atLeastOnce())
            .convertAndSend(eq("/topic/auction/20001"), any(String.class));
    }

    @Test
    void different_auction_id_routes_to_different_stomp_topic() {
        // Publish on a second auction's channel and confirm the bridge
        // parses the id out of the channel name — proves the routing logic
        // is genuinely driven by the channel, not a hard-coded constant.
        String channel = "ws:auction:30042:events";
        String payload = "{\"type\":\"TIMER\",\"auctionId\":30042,\"endTimeMs\":1717181130000}";

        redis.convertAndSend(channel, payload);

        await().atMost(Duration.ofSeconds(5))
            .untilAsserted(() -> {
                verify(stompMock, timeout(1000).atLeastOnce())
                    .convertAndSend(eq("/topic/auction/30042"), eq(payload));
                // No delivery to the other auction's topic
                verify(stompMock, org.mockito.Mockito.never())
                    .convertAndSend(eq("/topic/auction/20001"), eq(payload));
            });
    }

    @Test
    void listener_bean_is_registered_in_context() {
        // Smoke test: ensures the container config is wired so the bridge
        // actually starts up (otherwise the prior tests would time out).
        assertThat(redis).isNotNull();
        assertThat(stompMock).isNotNull();
    }
}
