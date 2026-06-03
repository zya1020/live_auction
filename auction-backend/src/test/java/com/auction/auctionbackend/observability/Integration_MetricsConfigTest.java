package com.auction.auctionbackend.observability;

import com.auction.auctionbackend.domain.auction.Auction;
import com.auction.auctionbackend.domain.auction.AuctionRepository;
import com.auction.auctionbackend.domain.auction.AuctionRule;
import com.auction.auctionbackend.domain.auction.AuctionRuleRepository;
import com.auction.auctionbackend.domain.bid.BidService;
import com.auction.auctionbackend.domain.user.User;
import com.auction.auctionbackend.domain.user.UserRepository;
import com.auction.auctionbackend.domain.wallet.Wallet;
import com.auction.auctionbackend.domain.wallet.WalletRepository;
import com.auction.auctionbackend.testsupport.AbstractIntegrationTest;
import com.auction.auctionbackend.testsupport.TestDataFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration coverage for {@link MetricsConfig} (plan Task 5.2, design §11.2).
 *
 * <p>Drives a real bid through {@link BidService#bid} so the {@code auction.bid.accepted}
 * and {@code auction.bid.rejected} counters tick, then hits
 * {@code /actuator/prometheus} over HTTP and asserts the Prometheus exposition
 * format contains the expected metric names.
 *
 * <p>The Prometheus registry rewrites Micrometer's dot.separated names to
 * underscored {@code _total}-suffixed names, so we assert on
 * {@code auction_bid_accepted_total} and {@code auction_bid_rejected_total}.
 */
class Integration_MetricsConfigTest extends AbstractIntegrationTest {

    @Autowired BidService bidService;
    @Autowired UserRepository userRepository;
    @Autowired AuctionRepository auctionRepository;
    @Autowired AuctionRuleRepository ruleRepository;
    @Autowired WalletRepository walletRepository;
    @Autowired StringRedisTemplate redis;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired TestRestTemplate http;
    @LocalServerPort int port;

    @BeforeEach
    @Transactional
    void cleanTestData() {
        jdbcTemplate.execute("SET FOREIGN_KEY_CHECKS = 0");
        for (String t : new String[]{"order_tbl", "bid_record", "auction_rule", "wallet_transaction", "wallet", "auction", "user"}) {
            jdbcTemplate.execute("TRUNCATE TABLE " + t);
        }
        jdbcTemplate.execute("SET FOREIGN_KEY_CHECKS = 1");
        for (String key : redis.keys("auction:*")) { redis.delete(key); }
        for (String key : redis.keys("bid:*")) { redis.delete(key); }
        for (String key : redis.keys("ws:auction:*")) { redis.delete(key); }
    }

    @Test
    void prometheus_endpoint_exposes_bid_metrics_after_bid_activity() {
        // Arrange: an ACTIVE auction with a wallet-funded bidder.
        User seller = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        Auction auction = TestDataFactory.makeAuction(Auction.Status.ACTIVE);
        auction.setSellerId(seller.getId());
        auction.setEndTime(Instant.now().plusSeconds(300));
        Auction saved = auctionRepository.save(auction);

        AuctionRule rule = new AuctionRule();
        rule.setAuctionId(saved.getId());
        rule.setStartPrice(new BigDecimal("0"));
        rule.setIncrement(new BigDecimal("10"));
        rule.setAutoExtend(true);
        rule.setExtendSeconds(30);
        rule.setDurationSeconds(300);
        rule.setPayTimeoutSeconds(1800);
        ruleRepository.save(rule);

        User bidder = userRepository.save(TestDataFactory.makeUser(User.Role.BIDDER));
        Wallet w = new Wallet();
        w.setUserId(bidder.getId());
        w.setBalance(new BigDecimal("1000"));
        w.setFrozenBalance(BigDecimal.ZERO);
        w.setVersion(0);
        walletRepository.save(w);

        // Pre-seed the Redis status/price keys the service reads.
        redis.opsForValue().set("auction:" + saved.getId() + ":status", "ACTIVE");
        redis.opsForValue().set("auction:" + saved.getId() + ":current_price", "0");
        redis.opsForValue().set("auction:" + saved.getId() + ":end_time",
            String.valueOf(saved.getEndTime().toEpochMilli()));

        // Act: one accepted bid + one debounced reject.
        bidService.bid(saved.getId(), bidder.getId(), new BigDecimal("10"));
        try {
            bidService.bid(saved.getId(), bidder.getId(), new BigDecimal("20"));
        } catch (Exception ignored) {
            // expected — BID_DEBOUNCED; the counter must have ticked before the throw
        }

        // Assert: prometheus exposition exposes both metric names.
        ResponseEntity<String> resp = http.getForEntity(
            "http://localhost:" + port + "/actuator/prometheus", String.class);
        assertThat(resp.getStatusCode().is2xxSuccessful()).isTrue();
        String body = resp.getBody();
        assertThat(body).isNotNull();
        assertThat(body)
            .as("auction.bid.accepted counter should be exposed after a successful bid")
            .contains("auction_bid_accepted_total");
        assertThat(body)
            .as("auction.bid.rejected counter should be exposed after a debounced reject")
            .contains("auction_bid_rejected_total");
        // The reason tag should surface the stable ErrorCode name (BID_DEBOUNCED).
        assertThat(body).contains("reason=\"BID_DEBOUNCED\"");
    }
}
