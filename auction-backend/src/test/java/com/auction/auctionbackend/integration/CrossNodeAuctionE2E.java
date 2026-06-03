package com.auction.auctionbackend.integration;

import com.auction.auctionbackend.domain.auction.Auction;
import com.auction.auctionbackend.domain.auction.AuctionRepository;
import com.auction.auctionbackend.domain.auction.AuctionRule;
import com.auction.auctionbackend.domain.auction.AuctionRuleRepository;
import com.auction.auctionbackend.domain.bid.BidRepository;
import com.auction.auctionbackend.domain.user.User;
import com.auction.auctionbackend.domain.user.UserRepository;
import com.auction.auctionbackend.domain.wallet.Wallet;
import com.auction.auctionbackend.domain.wallet.WalletRepository;
import com.auction.auctionbackend.testsupport.AbstractCrossNodeTest;
import com.auction.auctionbackend.testsupport.TestDataFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Cross-node end-to-end coverage (plan Task 6.4, design decision 11).
 *
 * <p>Boots two Spring contexts via {@link AbstractCrossNodeTest}, connects
 * {@code bidder1} to the first node and {@code bidder2} to the second, then
 * has {@code bidder1} send a bid. The bid is processed by node 1's
 * {@code BidService} (which publishes the broadcast onto Redis Pub/Sub) and
 * node 2's {@code WsBroadcastListener} is expected to deliver the broadcast
 * to its local STOMP subscribers — that's the proof that cross-node fan-out
 * works.</p>
 *
 * <p>Authentication is bypassed for this test by the synthetic
 * {@code test-token-{userId}} query string (see
 * {@code WebSocketAuthInterceptor#beforeHandshake}); the test profile is
 * active on both nodes by virtue of the {@code test,ws-nodeN} profile list.</p>
 *
 * <p><b>Client-side converter.</b> The {@link WebSocketStompClient} is used
 * with the default {@code SimpleMessageConverter} (no
 * {@code setMessageConverter} call). The reason is the receive path:
 * {@code DefaultStompSession.invokeHandler} (Spring Framework 6.2.x) calls
 * {@code MessageConverter.fromMessage(message, targetClass)} <em>unconditionally</em>
 * for every inbound MESSAGE frame. {@code MappingJackson2MessageConverter}
 * cannot convert a raw JSON object into {@code byte[]}, so the conversion
 * returns {@code null} and the frame is dropped with a
 * {@code MessageConversionException}. {@code SimpleMessageConverter.fromMessage}
 * just returns the payload as-is when the target class is assignable, which
 * is what we want. The send-side cost is that we serialise the bid JSON
 * ourselves (the default converter doesn't know how to encode a POJO) — the
 * server's {@code BidController} still uses Spring's stock
 * {@code MappingJackson2MessageConverter} to decode the JSON into a
 * {@code BidMessage}, so the wire format is standard.</p>
 *
 * <p><b>Cleanup.</b> The two contexts share the same MySQL and Redis. We
 * truncate the per-test tables in {@link #cleanTestData} so a re-run against
 * the shared docker-compose DB is idempotent, and we wipe any leftover
 * auction/bid/lock keys in Redis so the broadcast key namespace doesn't carry
 * state from a prior test.</p>
 */
class CrossNodeAuctionE2E extends AbstractCrossNodeTest {

    private static final Logger log = LoggerFactory.getLogger(CrossNodeAuctionE2E.class);

    private UserRepository userRepo;
    private AuctionRepository auctionRepo;
    private AuctionRuleRepository ruleRepo;
    private WalletRepository walletRepo;
    private BidRepository bidRepo;
    private StringRedisTemplate redis;
    private JdbcTemplate jdbc;

    @BeforeEach
    void cleanTestData() {
        // Resolve beans from the first node. The two contexts share the same
        // MySQL/Redis, so resolving from node1 is sufficient for cleanup.
        userRepo = node1.getBean(UserRepository.class);
        auctionRepo = node1.getBean(AuctionRepository.class);
        ruleRepo = node1.getBean(AuctionRuleRepository.class);
        walletRepo = node1.getBean(WalletRepository.class);
        bidRepo = node1.getBean(BidRepository.class);
        redis = node1.getBean(StringRedisTemplate.class);
        jdbc = node1.getBean(JdbcTemplate.class);

        // FK-aware truncate so reruns against the shared auction_test DB are idempotent.
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 0");
        for (String t : new String[]{
            "order_tbl", "bid_record", "auction_rule", "wallet_transaction", "wallet", "auction", "user"
        }) {
            jdbc.execute("TRUNCATE TABLE " + t);
        }
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 1");

        // Drop any leftover per-auction hot keys (status, current_price, ranking, ...).
        for (String key : redis.keys("auction:*")) {
            redis.delete(key);
        }
        // Drop any leftover debounce / lock keys.
        for (String key : redis.keys("bid:*")) {
            redis.delete(key);
        }
        for (String key : redis.keys("lock:auction:*")) {
            redis.delete(key);
        }
        // Wipe rate-limiter buckets. Redisson stores per-user/per-auction QPS
        // state under these keys; without cleanup the second test would see
        // a stale 429 from the first test's userId (test users are minted with
        // nanoTime() but recycled ids from a prior class run still linger).
        for (String key : redis.keys("rate:*")) {
            redis.delete(key);
        }
        for (String key : redis.keys("{rate:*")) {
            redis.delete(key);
        }
        // Don't touch ws:auction:* — those are Pub/Sub channels, not keys, so
        // redis.keys() returns nothing for them. Any in-flight pub/sub message
        // for a previous auction is simply ignored by the listener since the
        // channel id won't match anything in this test.
    }

    @Test
    void bid_on_node1_observed_on_node2_with_previous_leader() throws Exception {
        // ---------------------------------------------------------------
        // Arrange: seller, two bidders with funded wallets, ACTIVE auction.
        // ---------------------------------------------------------------
        User seller = userRepo.save(TestDataFactory.makeUser(User.Role.HOST));
        User bidder1 = userRepo.save(TestDataFactory.makeUser(User.Role.BIDDER));
        User bidder2 = userRepo.save(TestDataFactory.makeUser(User.Role.BIDDER));

        // Bidders need wallets or BidService.freeze throws.
        walletRepo.save(makeWallet(bidder1.getId(), "1000"));
        walletRepo.save(makeWallet(bidder2.getId(), "1000"));

        Auction auction = auctionRepo.save(seedAuction(seller.getId()));

        // Seed Redis hot-path state the BidService reads on the hot path
        // (status, current price, end time). end_time is set 5 minutes in the
        // future so the decision-3 extend window (last 10s) doesn't fire and
        // we observe a plain BID, not a BID+EXTEND combo.
        long endTimeMs = Instant.now().plusSeconds(300).toEpochMilli();
        redis.opsForValue().set("auction:" + auction.getId() + ":status", "ACTIVE");
        redis.opsForValue().set("auction:" + auction.getId() + ":current_price", "0");
        redis.opsForValue().set("auction:" + auction.getId() + ":end_time", String.valueOf(endTimeMs));

        // ---------------------------------------------------------------
        // Connect bidder1 to node1 and bidder2 to node2 via WebSocketStompClient.
        // The `?token=test-token-{userId}` is recognised by
        // WebSocketAuthInterceptor under the `test` profile (both nodes have
        // it active via the `test,ws-nodeN` profile list).
        // ---------------------------------------------------------------
        WebSocketStompClient client1 = new WebSocketStompClient(new StandardWebSocketClient());
        StompSession s1 = client1.connectAsync(
            "ws://localhost:" + NODE1_PORT + "/ws/auction?token=" + makeToken(bidder1.getId()),
            new WebSocketHttpHeaders(),
            new StompSessionHandlerAdapter() {
                @Override
                public void handleException(StompSession session, StompCommand command, StompHeaders headers, byte[] payload, Throwable exception) {
                    log.error("s1 STOMP exception: command={}, err={}", command, exception.toString(), exception);
                }

                @Override
                public void handleTransportError(StompSession session, Throwable exception) {
                    log.error("s1 transport error: {}", exception.toString(), exception);
                }
            }
        ).get(5, TimeUnit.SECONDS);

        WebSocketStompClient client2 = new WebSocketStompClient(new StandardWebSocketClient());
        StompSession s2 = client2.connectAsync(
            "ws://localhost:" + NODE2_PORT + "/ws/auction?token=" + makeToken(bidder2.getId()),
            new WebSocketHttpHeaders(),
            new StompSessionHandlerAdapter() {
                @Override
                public void handleException(StompSession session, StompCommand command, StompHeaders headers, byte[] payload, Throwable exception) {
                    log.error("s2 STOMP exception: command={}, err={}", command, exception.toString(), exception);
                }

                @Override
                public void handleTransportError(StompSession session, Throwable exception) {
                    log.error("s2 transport error: {}", exception.toString(), exception);
                }
            }
        ).get(5, TimeUnit.SECONDS);

        try {
            // bidder2 subscribes to the auction topic on node2. The handler
            // hands every received frame to a thread-safe queue so the test
            // thread can poll with a timeout.
            //
            // <p>Payload type is {@code byte[].class} (NOT {@code String.class}
            // or {@code Map.class}). The default {@code SimpleMessageConverter}
            // passes the raw STOMP frame body through unchanged when the
            // target class is assignable — see the class-level Javadoc for the
            // rationale.
            LinkedBlockingQueue<String> receivedOnNode2 = new LinkedBlockingQueue<>();
            s2.subscribe("/topic/auction/" + auction.getId(), new StompFrameHandler() {
                @Override
                public Type getPayloadType(StompHeaders headers) {
                    return byte[].class;
                }

                @Override
                public void handleFrame(StompHeaders headers, Object payload) {
                    receivedOnNode2.offer(new String((byte[]) payload, StandardCharsets.UTF_8));
                }
            });

            // Give the broker a moment to register the SUBSCRIBE on the
            // server side before we publish the bid. Without this small
            // window, a fast path on a CI runner could publish the bid
            // before the subscription is wired up, and the broadcast would
            // be silently dropped.
            Thread.sleep(500);

            // ---------------------------------------------------------------
            // Act: bidder1 places the first bid on node1.
            // ---------------------------------------------------------------
            // The STOMP frame body must be a byte[] (StompSubProtocolHandler
            // casts the payload to byte[] before encoding the frame), so we
            // serialise the bid JSON to UTF-8 bytes ourselves. The server's
            // MappingJackson2MessageConverter decodes the JSON into a
            // BidMessage via the @MessageMapping handler.
            byte[] bidJsonBytes = "{\"price\":10}".getBytes(StandardCharsets.UTF_8);
            s1.send("/app/auction/" + auction.getId() + "/bid", bidJsonBytes);

            // ---------------------------------------------------------------
            // Assert: bidder2 (subscribed on node2) receives the BID broadcast.
            // ---------------------------------------------------------------
            String bidMsg = receivedOnNode2.poll(10, TimeUnit.SECONDS);
            assertThat(bidMsg)
                .as("node2 should receive the BID broadcast published from node1 within 10s")
                .isNotNull();
            assertThat(bidMsg).contains("\"type\":\"BID\"");
            assertThat(bidMsg).contains("\"userId\":" + bidder1.getId());
            // The Redis Pub/Sub payload is serialised by
            // GenericJackson2JsonRedisSerializer, which embeds a type tag and
            // wraps BigDecimal values as a [fqcn, value] tuple — so the
            // literal \"price\":10 never appears. Assert the wire shape we
            // actually get.
            assertThat(bidMsg).contains("\"price\":[\"java.math.BigDecimal\",10]");
            // First bid → previousLeaderId is null in the broadcast payload.
            assertThat(bidMsg).contains("\"previousLeaderId\":null");

            // Sanity-check side effects in MySQL (visible from either node).
            List<?> bids = bidRepo.findByAuctionId(auction.getId());
            assertThat(bids).hasSize(1);
        } finally {
            // Best-effort close. The contexts are torn down in @AfterAll, but
            // we close the sessions here so the server-side session registry
            // doesn't leak for the rest of the test class.
            try {
                s1.disconnect();
            } catch (RuntimeException ignored) {
                // best-effort
            }
            try {
                s2.disconnect();
            } catch (RuntimeException ignored) {
                // best-effort
            }
        }
    }

    @Test
    void second_bid_triggers_extend_observed_on_other_node() throws Exception {
        // ---------------------------------------------------------------
        // Arrange: seller, two bidders with funded wallets, ACTIVE auction
        // whose end_time is INSIDE the 10s auto-extend window (12s from now).
        // AuctionRule.autoExtend=true and extendSeconds=30 — the bid landing
        // in the last 10s will therefore push newEndTime = original + 30s.
        // ---------------------------------------------------------------
        User seller = userRepo.save(TestDataFactory.makeUser(User.Role.HOST));
        User bidder1 = userRepo.save(TestDataFactory.makeUser(User.Role.BIDDER));
        User bidder2 = userRepo.save(TestDataFactory.makeUser(User.Role.BIDDER));

        walletRepo.save(makeWallet(bidder1.getId(), "1000"));
        walletRepo.save(makeWallet(bidder2.getId(), "1000"));

        Auction auction = auctionRepo.save(seedAuction(seller.getId()));

        // Seed Redis hot-path state. Use endTime = now + 8s so the bid is
        // guaranteed to land inside the EXTEND_WINDOW_MS=10_000L window
        // (BidService step 8): now + 10_000 >= endTime && endTime > now.
        // 8s leaves headroom over the typical 0.5–1s it takes for the
        // STOMP send to be processed server-side. (The plan originally said
        // 12s, but with a 10s extend window a 12s endTime is unreachable for
        // the bid path — we adjusted to 8s to keep the test stable.)
        long originalEndTimeMs = Instant.now().plusSeconds(8).toEpochMilli();
        redis.opsForValue().set("auction:" + auction.getId() + ":status", "ACTIVE");
        redis.opsForValue().set("auction:" + auction.getId() + ":current_price", "0");
        redis.opsForValue().set("auction:" + auction.getId() + ":end_time", String.valueOf(originalEndTimeMs));

        // ---------------------------------------------------------------
        // Connect bidder1 to node1 and bidder2 to node2.
        // ---------------------------------------------------------------
        WebSocketStompClient client1 = new WebSocketStompClient(new StandardWebSocketClient());
        StompSession s1 = client1.connectAsync(
            "ws://localhost:" + NODE1_PORT + "/ws/auction?token=" + makeToken(bidder1.getId()),
            new WebSocketHttpHeaders(),
            new StompSessionHandlerAdapter() {
                @Override
                public void handleException(StompSession session, StompCommand command, StompHeaders headers, byte[] payload, Throwable exception) {
                    log.error("s1 STOMP exception: command={}, err={}", command, exception.toString(), exception);
                }

                @Override
                public void handleTransportError(StompSession session, Throwable exception) {
                    log.error("s1 transport error: {}", exception.toString(), exception);
                }
            }
        ).get(5, TimeUnit.SECONDS);

        WebSocketStompClient client2 = new WebSocketStompClient(new StandardWebSocketClient());
        StompSession s2 = client2.connectAsync(
            "ws://localhost:" + NODE2_PORT + "/ws/auction?token=" + makeToken(bidder2.getId()),
            new WebSocketHttpHeaders(),
            new StompSessionHandlerAdapter() {
                @Override
                public void handleException(StompSession session, StompCommand command, StompHeaders headers, byte[] payload, Throwable exception) {
                    log.error("s2 STOMP exception: command={}, err={}", command, exception.toString(), exception);
                }

                @Override
                public void handleTransportError(StompSession session, Throwable exception) {
                    log.error("s2 transport error: {}", exception.toString(), exception);
                }
            }
        ).get(5, TimeUnit.SECONDS);

        try {
            // bidder2 subscribes to the auction topic on node2.
            LinkedBlockingQueue<String> receivedOnNode2 = new LinkedBlockingQueue<>();
            s2.subscribe("/topic/auction/" + auction.getId(), new StompFrameHandler() {
                @Override
                public Type getPayloadType(StompHeaders headers) {
                    return byte[].class;
                }

                @Override
                public void handleFrame(StompHeaders headers, Object payload) {
                    receivedOnNode2.offer(new String((byte[]) payload, StandardCharsets.UTF_8));
                }
            });

            // Wait for the SUBSCRIBE to register on the broker.
            Thread.sleep(500);

            // ---------------------------------------------------------------
            // Act: bidder1 places a bid of 10 from node1, inside the extend
            // window. BidService will (a) persist the bid, (b) bump Redis
            // end_time by extendSeconds*1000 = 30_000ms, (c) publish a BID
            // envelope carrying the new endTime in `newEndTimeMs`.
            // ---------------------------------------------------------------
            byte[] bidJsonBytes = "{\"price\":10}".getBytes(StandardCharsets.UTF_8);
            s1.send("/app/auction/" + auction.getId() + "/bid", bidJsonBytes);

            // ---------------------------------------------------------------
            // Assert: bidder2 (subscribed on node2) receives the BID broadcast
            // with the EXTEND signal embedded in `newEndTimeMs`.
            //
            // NOTE on wire shape: the v1 BidService implementation does NOT
            // publish a separate "EXTEND" message type. The auto-extend
            // decision (plan §2.3, design decision 3) simply updates the
            // newEndTimeMs field of the regular BID broadcast. So the proof
            // that EXTEND fired is exactly that the broadcast on the other
            // node carries newEndTimeMs = originalEndTimeMs + 30_000ms.
            // ---------------------------------------------------------------
            String bidMsg = receivedOnNode2.poll(10, TimeUnit.SECONDS);
            assertThat(bidMsg)
                .as("node2 should receive the BID-with-EXTEND broadcast within 10s")
                .isNotNull();
            assertThat(bidMsg).contains("\"type\":\"BID\"");
            assertThat(bidMsg).contains("\"userId\":" + bidder1.getId());
            assertThat(bidMsg).contains("\"auctionId\":" + auction.getId());

            // The BigDecimal wire shape: ["java.math.BigDecimal",10]
            assertThat(bidMsg).contains("\"price\":[\"java.math.BigDecimal\",10]");

            // The key EXTEND assertion: newEndTimeMs in the broadcast is the
            // original endTime + extendSeconds(30)*1000. Redis stores the
            // extended time as a raw ms-long string, so the broadcast carries
            // the same number (no BigDecimal tag because the field is Long).
            // We assert the broadcast matches Redis and the delta is ~30s.
            String redisEndStr = redis.opsForValue().get("auction:" + auction.getId() + ":end_time");
            assertThat(redisEndStr).isNotNull();
            long redisEnd = Long.parseLong(redisEndStr);
            long redisDelta = redisEnd - originalEndTimeMs;
            assertThat(redisDelta)
                .as("Redis end_time delta should be extendSeconds*1000 = 30_000ms")
                .isBetween(29_000L, 31_000L);

            // The broadcast's newEndTimeMs should match the Redis value.
            String expectedNewEndMs = "\"newEndTimeMs\":" + redisEnd;
            assertThat(bidMsg)
                .as("broadcast.newEndTimeMs should carry the extended end time (Redis=%s)", redisEnd)
                .contains(expectedNewEndMs);
        } finally {
            try { s1.disconnect(); } catch (RuntimeException ignored) {}
            try { s2.disconnect(); } catch (RuntimeException ignored) {}
        }
    }

    // -----------------------------------------------------------------------
    // helpers
    // -----------------------------------------------------------------------

    private static Wallet makeWallet(Long userId, String balance) {
        Wallet w = new Wallet();
        w.setUserId(userId);
        w.setBalance(new BigDecimal(balance));
        w.setFrozenBalance(BigDecimal.ZERO);
        w.setVersion(0);
        return w;
    }

    private Auction seedAuction(Long sellerId) {
        Auction a = TestDataFactory.makeAuction(Auction.Status.ACTIVE);
        a.setSellerId(sellerId);
        a.setStartTime(Instant.now().minusSeconds(60));
        a.setEndTime(Instant.now().plusSeconds(300));
        Auction saved = auctionRepo.save(a);

        AuctionRule r = new AuctionRule();
        r.setAuctionId(saved.getId());
        r.setStartPrice(BigDecimal.ZERO);
        r.setIncrement(new BigDecimal("10"));
        r.setMaxPrice(null);
        r.setAutoExtend(true);
        r.setExtendSeconds(30);
        r.setDurationSeconds(300);
        r.setPayTimeoutSeconds(1800);
        ruleRepo.save(r);
        return saved;
    }

    /**
     * Synthetic token format accepted by {@code WebSocketAuthInterceptor} under
     * the {@code test} profile. Production traffic goes through {@code JwtUtil}.
     */
    private static String makeToken(Long userId) {
        return "test-token-" + userId;
    }
}
