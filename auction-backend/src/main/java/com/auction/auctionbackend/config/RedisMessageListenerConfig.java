package com.auction.auctionbackend.config;

import com.auction.auctionbackend.ws.WsBroadcastListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.PatternTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.data.redis.listener.Topic;

/**
 * Wires the Redis Pub/Sub listener container for cross-node WS broadcast
 * (plan Task 2.4, design §7.3, decision 11).
 *
 * <p>The container subscribes to the pattern {@code ws:auction:*:events}.
 * Any node that publishes a message on a channel matching this pattern
 * (e.g. {@code BidService#bid} → {@code ws:auction:20001:events}) will be
 * picked up by every cluster node's local
 * {@link WsBroadcastListener} and fanned out to its STOMP subscribers on
 * {@code /topic/auction/{auctionId}}. This is what makes a single-node
 * broadcast become a cluster-wide broadcast without changing the publisher
 * contract.
 *
 * <p>Connection factory: we use Spring Data's auto-configured
 * {@link RedisConnectionFactory} (backed by Lettuce by default, driven by
 * {@code spring.data.redis.host} / {@code spring.data.redis.port}). The
 * plan's reference snippet mentions {@code RedissonConnectionFactory}, but
 * with both {@code spring-boot-starter-data-redis} and
 * {@code redisson-spring-boot-starter} on the classpath the Spring Data
 * factory is the one wired into the application context and is what
 * {@code redisObjectTemplate} already uses — keeping the listener container
 * on the same factory avoids cross-driver channel-registration surprises.
 *
 * <p>The container starts on context refresh and shuts down on context
 * close, so it follows the Spring application lifecycle automatically.
 */
@Configuration
public class RedisMessageListenerConfig {

    private static final Logger log = LoggerFactory.getLogger(RedisMessageListenerConfig.class);

    /** Subscribed by every node — fan-out happens via the broker. */
    public static final String WS_EVENTS_PATTERN = "ws:auction:*:events";

    @Autowired
    private WsBroadcastListener listener;

    @Bean
    public RedisMessageListenerContainer redisMessageListenerContainer(
            RedisConnectionFactory connectionFactory) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        Topic topic = new PatternTopic(WS_EVENTS_PATTERN);
        container.addMessageListener(listener, topic);
        log.info("Redis Pub/Sub listener subscribed: pattern={}, listener={}",
            WS_EVENTS_PATTERN, listener.getClass().getSimpleName());
        return container;
    }
}
