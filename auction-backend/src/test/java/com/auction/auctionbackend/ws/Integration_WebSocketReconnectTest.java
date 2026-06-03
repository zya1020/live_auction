package com.auction.auctionbackend.ws;

import com.auction.auctionbackend.domain.auction.Auction;
import com.auction.auctionbackend.domain.auction.AuctionRepository;
import com.auction.auctionbackend.domain.auction.AuctionRule;
import com.auction.auctionbackend.domain.auction.AuctionRuleRepository;
import com.auction.auctionbackend.domain.bid.BidResult;
import com.auction.auctionbackend.domain.bid.BidService;
import com.auction.auctionbackend.domain.user.User;
import com.auction.auctionbackend.domain.user.UserRepository;
import com.auction.auctionbackend.domain.wallet.Wallet;
import com.auction.auctionbackend.domain.wallet.WalletRepository;
import com.auction.auctionbackend.testsupport.AbstractIntegrationTest;
import com.auction.auctionbackend.testsupport.TestDataFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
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
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Design §7.4 / plan Task 6.x — WebSocket auto-reconnect coverage.
 *
 * <p>The front-end {@code stompClient.ts} is configured with
 * {@code reconnectDelay: 5000} so a dropped socket is automatically
 * re-established with the same JWT. This test verifies the backend
 * end of that contract:</p>
 *
 * <ol>
 *   <li>The same JWT can open <b>two</b> consecutive STOMP sessions against
 *       the same backend (proves the second handshake after a disconnect
 *       is accepted, not blacklisted as a duplicate).</li>
 *   <li>A fresh SUBSCRIBE on the second session still receives broadcasts
 *       (proves the broker still routes to a reconnected client).</li>
 * </ol>
 *
 * <p>We model the test as: s1 connects, subscribes, receives one bid,
 * then disconnects; s2 connects with the <em>same</em> test token,
 * subscribes, and we then publish a bid via the service layer (not via
 * the WebSocket — s1 is already gone) and assert s2 receives the
 * broadcast. That mirrors a real reconnect: the client comes back up
 * and immediately re-subscribes, then the next server-side event
 * arrives.</p>
 *
 * <p>Boots a single context via {@link AbstractIntegrationTest}; the
 * dynamic HTTP port comes from {@link LocalServerPort}. The
 * {@code test} profile is active so the synthetic
 * {@code test-token-{userId}} token bypass in
 * {@code WebSocketAuthInterceptor} is available.</p>
 */
class Integration_WebSocketReconnectTest extends AbstractIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(Integration_WebSocketReconnectTest.class);

    @Autowired UserRepository userRepository;
    @Autowired AuctionRepository auctionRepository;
    @Autowired AuctionRuleRepository ruleRepository;
    @Autowired WalletRepository walletRepository;
    @Autowired BidService bidService;
    @Autowired StringRedisTemplate redis;
    @Autowired JdbcTemplate jdbc;
    @LocalServerPort int port;

    @BeforeEach
    void cleanTestData() {
        // FK-aware truncate so reruns against the shared docker DB are
        // idempotent. Same set of tables the other WebSocket/bid tests wipe.
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 0");
        for (String t : new String[]{
            "order_tbl", "bid_record", "auction_rule", "wallet_transaction", "wallet", "auction", "user"
        }) {
            jdbc.execute("TRUNCATE TABLE " + t);
        }
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 1");

        for (String key : redis.keys("auction:*")) {
            redis.delete(key);
        }
        for (String key : redis.keys("bid:*")) {
            redis.delete(key);
        }
        for (String key : redis.keys("lock:auction:*")) {
            redis.delete(key);
        }
        // Wipe rate-limiter state so a re-run starts with a fresh per-user
        // QPS budget (the bucket persists in Redis across test classes).
        for (String key : redis.keys("rate:*")) {
            redis.delete(key);
        }
        for (String key : redis.keys("{rate:*")) {
            redis.delete(key);
        }
    }

    @Test
    void second_session_with_same_token_receives_broadcast_after_disconnect() throws Exception {
        // ----------------------------------------------------------------
        // Arrange: seller, bidder, ACTIVE auction. The bidder is the user
        // we will authenticate as on both STOMP sessions; the bid itself
        // is sent through the BidService directly (not via a STOMP SEND
        // frame) because the spec wants to verify the second session
        // receives a broadcast after the first one disconnected.
        // ----------------------------------------------------------------
        User seller = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        User bidder = userRepository.save(TestDataFactory.makeUser(User.Role.BIDDER));

        Wallet w = new Wallet();
        w.setUserId(bidder.getId());
        w.setBalance(new BigDecimal("1000"));
        w.setFrozenBalance(BigDecimal.ZERO);
        w.setVersion(0);
        walletRepository.save(w);

        Auction auction = TestDataFactory.makeAuction(Auction.Status.ACTIVE);
        auction.setSellerId(seller.getId());
        auction.setStartTime(Instant.now().minusSeconds(60));
        auction.setEndTime(Instant.now().plusSeconds(300));
        Auction saved = auctionRepository.save(auction);

        AuctionRule rule = new AuctionRule();
        rule.setAuctionId(saved.getId());
        rule.setStartPrice(BigDecimal.ZERO);
        rule.setIncrement(new BigDecimal("10"));
        rule.setMaxPrice(null);
        rule.setAutoExtend(false);     // keep the test scope tight: just a BID, not BID+EXTEND
        rule.setExtendSeconds(30);
        rule.setDurationSeconds(300);
        rule.setPayTimeoutSeconds(1800);
        ruleRepository.save(rule);

        // Pre-seed Redis hot-path state (BidService reads from Redis, not
        // MySQL, on the hot path).
        long endTimeMs = Instant.now().plusSeconds(300).toEpochMilli();
        redis.opsForValue().set("auction:" + saved.getId() + ":status", "ACTIVE");
        redis.opsForValue().set("auction:" + saved.getId() + ":current_price", "0");
        redis.opsForValue().set("auction:" + saved.getId() + ":end_time", String.valueOf(endTimeMs));

        String token = "test-token-" + bidder.getId();
        String wsUrl = "ws://localhost:" + port + "/ws/auction?token=" + token;

        // ----------------------------------------------------------------
        // Session 1: connect, subscribe, send a bid, receive own broadcast.
        // ----------------------------------------------------------------
        WebSocketStompClient client1 = new WebSocketStompClient(new StandardWebSocketClient());
        StompSession s1 = client1.connectAsync(
            wsUrl, new WebSocketHttpHeaders(),
            new StompSessionHandlerAdapter() {
                @Override
                public void handleException(StompSession session, StompCommand command, StompHeaders headers, byte[] payload, Throwable exception) {
                    log.error("s1 STOMP exception: {}", exception.toString(), exception);
                }
                @Override
                public void handleTransportError(StompSession session, Throwable exception) {
                    log.error("s1 transport error: {}", exception.toString(), exception);
                }
            }
        ).get(5, TimeUnit.SECONDS);

        LinkedBlockingQueue<String> receivedOnS1 = new LinkedBlockingQueue<>();
        try {
            s1.subscribe("/topic/auction/" + saved.getId(), new StompFrameHandler() {
                @Override
                public Type getPayloadType(StompHeaders headers) {
                    return byte[].class;
                }
                @Override
                public void handleFrame(StompHeaders headers, Object payload) {
                    receivedOnS1.offer(new String((byte[]) payload, StandardCharsets.UTF_8));
                }
            });
            // Give the broker a moment to register the SUBSCRIBE.
            Thread.sleep(300);

            // s1 sends a bid via the service. We use the service (not a
            // SEND frame) so the broadcast is unconditionally published —
            // testing the broker path, not the SEND-path controller.
            BidResult r1 = bidService.bid(saved.getId(), bidder.getId(), new BigDecimal("10"));
            assertThat(r1.isHitMax()).isFalse();

            // s1 must receive the broadcast it triggered. (Same-process
            // STOMP broker fans out to every subscriber on its topic, so
            // s1 — which just subscribed — is in the fan-out list.)
            String s1Msg = receivedOnS1.poll(10, TimeUnit.SECONDS);
            assertThat(s1Msg)
                .as("session 1 should receive the broadcast it triggered")
                .isNotNull();
            assertThat(s1Msg).contains("\"type\":\"BID\"");
            assertThat(s1Msg).contains("\"userId\":" + bidder.getId());
        } finally {
            try { s1.disconnect(); } catch (RuntimeException ignored) {}
        }

        // ----------------------------------------------------------------
        // Simulate the disconnect. Small sleep so the server-side session
        // registry can settle — without it, a fast re-handshake can race
        // with the disconnect callback.
        // ----------------------------------------------------------------
        Thread.sleep(300);

        // ----------------------------------------------------------------
        // Session 2: reconnect with the same token, subscribe, then have
        // a second bid fired through the service. s2 must receive the
        // broadcast — proving the second handshake was accepted and the
        // broker still routes to it.
        // ----------------------------------------------------------------
        WebSocketStompClient client2 = new WebSocketStompClient(new StandardWebSocketClient());
        StompSession s2 = client2.connectAsync(
            wsUrl, new WebSocketHttpHeaders(),
            new StompSessionHandlerAdapter() {
                @Override
                public void handleException(StompSession session, StompCommand command, StompHeaders headers, byte[] payload, Throwable exception) {
                    log.error("s2 STOMP exception: {}", exception.toString(), exception);
                }
                @Override
                public void handleTransportError(StompSession session, Throwable exception) {
                    log.error("s2 transport error: {}", exception.toString(), exception);
                }
            }
        ).get(5, TimeUnit.SECONDS);

        LinkedBlockingQueue<String> receivedOnS2 = new LinkedBlockingQueue<>();
        try {
            s2.subscribe("/topic/auction/" + saved.getId(), new StompFrameHandler() {
                @Override
                public Type getPayloadType(StompHeaders headers) {
                    return byte[].class;
                }
                @Override
                public void handleFrame(StompHeaders headers, Object payload) {
                    receivedOnS2.offer(new String((byte[]) payload, StandardCharsets.UTF_8));
                }
            });
            // Allow the SUBSCRIBE to register before we publish.
            Thread.sleep(300);

            // Fire a second bid through the service — first bidder is
            // debounced for 2s, so the same user can't bid; bump price
            // to satisfy min-increment and bypass debounce by waiting.
            // We wait the full debounce window so the same user can
            // legitimately place a second bid at a higher price.
            Thread.sleep(2_100);
            BidResult r2 = bidService.bid(saved.getId(), bidder.getId(), new BigDecimal("20"));
            assertThat(r2.isHitMax()).isFalse();

            // s2 must receive the broadcast.
            String s2Msg = receivedOnS2.poll(10, TimeUnit.SECONDS);
            assertThat(s2Msg)
                .as("session 2 (reconnect) should receive the broadcast")
                .isNotNull();
            assertThat(s2Msg).contains("\"type\":\"BID\"");
            assertThat(s2Msg).contains("\"userId\":" + bidder.getId());
            // The price on the wire is the second bid (20).
            assertThat(s2Msg).contains("\"price\":[\"java.math.BigDecimal\",20]");
        } finally {
            try { s2.disconnect(); } catch (RuntimeException ignored) {}
        }
    }
}
