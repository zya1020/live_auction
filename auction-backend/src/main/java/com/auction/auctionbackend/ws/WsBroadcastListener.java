package com.auction.auctionbackend.ws;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/**
 * Bridges Redis Pub/Sub channel messages back to STOMP topics (plan Task 2.4,
 * design §7.3, decision 11).
 *
 * <p>Subscribes to the pattern {@code ws:auction:*:events} on the
 * {@link org.springframework.data.redis.listener.RedisMessageListenerContainer}
 * declared in {@code RedisMessageListenerConfig}. When a node receives a
 * message on this pattern, it parses the channel name to extract the
 * {@code auctionId} and republishes the payload to the local STOMP topic
 * {@code /topic/auction/{auctionId}}. This is the cross-node fan-out path
 * that lets a bid handled on node A appear on subscribers of node B in a
 * multi-node WS cluster.
 *
 * <p><b>Channel format.</b> The publisher (see {@code BidService#bid},
 * {@code TimerBroadcastScheduler}) uses
 * {@code ws:auction:{auctionId}:events} where {@code auctionId} is a numeric
 * string. We split on {@code ':'} and treat the third segment as the id.
 *
 * <p><b>Payload.</b> The body is forwarded verbatim — {@code BidService}
 * publishes JSON via {@code GenericJackson2JsonRedisSerializer}, so what
 * arrives here is the same JSON string the STOMP broker will fan out to
 * subscribers.
 */
@Component
public class WsBroadcastListener implements MessageListener {

    private static final Logger log = LoggerFactory.getLogger(WsBroadcastListener.class);

    /** Channel pattern: {@code ws:auction:{auctionId}:events}. */
    private static final String CHANNEL_PREFIX = "ws:auction:";
    private static final String CHANNEL_SUFFIX = ":events";
    private static final int CHANNEL_SEGMENT_INDEX = 2;
    private static final int EXPECTED_SEGMENT_COUNT = 4;

    @Autowired
    private SimpMessagingTemplate stomp;

    @Override
    public void onMessage(Message message, byte[] pattern) {
        if (message == null) {
            return;
        }
        String channel = null;
        String auctionId = null;
        String body = null;
        try {
            channel = new String(message.getChannel(), StandardCharsets.UTF_8);
            String[] parts = channel.split(":");
            if (parts.length != EXPECTED_SEGMENT_COUNT
                    || !CHANNEL_PREFIX.equals(parts[0] + ":" + parts[1] + ":")
                    || !CHANNEL_SUFFIX.equals(":" + parts[3])) {
                log.warn("Skipping malformed Pub/Sub channel: {}", channel);
                return;
            }
            auctionId = parts[CHANNEL_SEGMENT_INDEX];
            body = new String(message.getBody(), StandardCharsets.UTF_8);
        } catch (RuntimeException parseErr) {
            log.error("Failed to parse Redis Pub/Sub message: channel={}", channel, parseErr);
            return;
        }

        String destination = "/topic/auction/" + auctionId;
        try {
            stomp.convertAndSend(destination, body);
            if (log.isDebugEnabled()) {
                log.debug("Routed Pub/Sub → STOMP: channel={} → {} bytes={}",
                    channel, destination, body == null ? 0 : body.length());
            }
        } catch (RuntimeException stompErr) {
            log.error("STOMP fan-out failed: channel={} → {}", channel, destination, stompErr);
        }
    }
}
