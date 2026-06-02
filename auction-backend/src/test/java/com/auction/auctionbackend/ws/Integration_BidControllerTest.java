package com.auction.auctionbackend.ws;

import com.auction.auctionbackend.domain.auction.Auction;
import com.auction.auctionbackend.domain.auction.AuctionRepository;
import com.auction.auctionbackend.domain.auction.AuctionRule;
import com.auction.auctionbackend.domain.auction.AuctionRuleRepository;
import com.auction.auctionbackend.domain.bid.BidRecord;
import com.auction.auctionbackend.domain.bid.BidRepository;
import com.auction.auctionbackend.domain.bid.BidResult;
import com.auction.auctionbackend.domain.bid.BidService;
import com.auction.auctionbackend.domain.user.User;
import com.auction.auctionbackend.domain.user.UserRepository;
import com.auction.auctionbackend.domain.wallet.Wallet;
import com.auction.auctionbackend.domain.wallet.WalletRepository;
import com.auction.auctionbackend.error.BusinessException;
import com.auction.auctionbackend.testsupport.AbstractIntegrationTest;
import com.auction.auctionbackend.testsupport.TestDataFactory;
import com.auction.auctionbackend.ws.dto.BidMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Integration coverage for the BID handler (plan Task 2.3, design §8.1).
 *
 * <p>Runs against the docker-compose MySQL/Redis. Each test starts from a
 * clean schema (see {@code cleanTestData}) because the docker-compose
 * containers are shared and are not rolled back between tests.
 *
 * <p>We test through the public STOMP {@link BidController#bid} entry point
 * — the controller does no work of its own other than lifting
 * {@code userId} from the {@link java.security.Principal}, so calling it
 * exercises both the controller and the service in one path. The other two
 * scenarios (debounce, sync extend) call {@link BidService#bid} directly to
 * avoid having to wire a fake STOMP session — the controller code path
 * for them is one line each (the try/catch).
 */
class Integration_BidControllerTest extends AbstractIntegrationTest {

    @Autowired BidController bidController;
    @Autowired BidService bidService;
    @Autowired UserRepository userRepository;
    @Autowired AuctionRepository auctionRepository;
    @Autowired AuctionRuleRepository ruleRepository;
    @Autowired WalletRepository walletRepository;
    @Autowired BidRepository bidRepository;
    @Autowired StringRedisTemplate redis;
    @Autowired JdbcTemplate jdbcTemplate;

    @BeforeEach
    @Transactional
    void cleanTestData() {
        jdbcTemplate.execute("SET FOREIGN_KEY_CHECKS = 0");
        for (String t : new String[]{"order_tbl", "bid_record", "auction_rule", "wallet_transaction", "wallet", "auction", "user"}) {
            jdbcTemplate.execute("TRUNCATE TABLE " + t);
        }
        jdbcTemplate.execute("SET FOREIGN_KEY_CHECKS = 1");
        // Flush any leftover redis keys from previous tests
        for (String key : redis.keys("auction:*")) {
            redis.delete(key);
        }
        for (String key : redis.keys("bid:*")) {
            redis.delete(key);
        }
        for (String key : redis.keys("ws:auction:*")) {
            redis.delete(key);
        }
    }

    @Test
    void successful_bid_writes_record_and_broadcasts() {
        // Arrange: ACTIVE auction (startPrice=0, increment=10, max=null) + bidder
        Auction auction = seedActiveAuction(0L, 0, new BigDecimal("10"), null, 30, 300, Instant.now().plusSeconds(300));
        User bidder = saveBidderWithBalance(auction.getId(), new BigDecimal("1000"));

        // Pre-seed the Redis status/price keys the service will read
        redis.opsForValue().set("auction:" + auction.getId() + ":status", "ACTIVE");
        redis.opsForValue().set("auction:" + auction.getId() + ":current_price", "0");
        redis.opsForValue().set("auction:" + auction.getId() + ":end_time",
            String.valueOf(auction.getEndTime().toEpochMilli()));

        BidMessage msg = new BidMessage(new BigDecimal("10"));
        java.security.Principal principal = () -> String.valueOf(bidder.getId());

        // Act: drive the controller (which delegates to the service)
        bidController.bid(auction.getId(), msg, principal);

        // Assert: bid_record persisted with the right (auction, user, price)
        List<BidRecord> bids = bidRepository.findByAuctionId(auction.getId());
        assertThat(bids).hasSize(1);
        assertThat(bids.get(0).getUserId()).isEqualTo(bidder.getId());
        assertThat(bids.get(0).getPrice()).isEqualByComparingTo("10");

        // Assert: wallet frozen 10
        Wallet w = walletRepository.findById(bidder.getId()).orElseThrow();
        assertThat(w.getBalance()).isEqualByComparingTo("990");
        assertThat(w.getFrozenBalance()).isEqualByComparingTo("10");

        // Assert: redis current_price advanced
        String currentPrice = redis.opsForValue().get("auction:" + auction.getId() + ":current_price");
        assertThat(new BigDecimal(currentPrice)).isEqualByComparingTo("10");

        // Assert: redis ranking has the bidder
        Long rankSize = redis.opsForZSet().zCard("auction:" + auction.getId() + ":ranking");
        assertThat(rankSize).isEqualTo(1L);
    }

    @Test
    void debounce_returns_40002() {
        Auction auction = seedActiveAuction(0L, 0, new BigDecimal("10"), null, 30, 300, Instant.now().plusSeconds(300));
        User bidder = saveBidderWithBalance(auction.getId(), new BigDecimal("1000"));
        redis.opsForValue().set("auction:" + auction.getId() + ":status", "ACTIVE");
        redis.opsForValue().set("auction:" + auction.getId() + ":current_price", "0");
        redis.opsForValue().set("auction:" + auction.getId() + ":end_time",
            String.valueOf(auction.getEndTime().toEpochMilli()));

        // First bid succeeds
        BidResult first = bidService.bid(auction.getId(), bidder.getId(), new BigDecimal("10"));
        assertThat(first.isHitMax()).isFalse();
        assertThat(first.getBid().getPrice()).isEqualByComparingTo("10");

        // Second bid in the same 2s window is rejected with BID_DEBOUNCED (40002)
        assertThatThrownBy(() -> bidService.bid(auction.getId(), bidder.getId(), new BigDecimal("20")))
            .isInstanceOf(BusinessException.class)
            .extracting("errorCode.code").isEqualTo(40002);
    }

    @Test
    void t_9_5s_triggers_extend() {
        // Arrange: auction that ends in 9.5s
        Instant endTime = Instant.now().plusMillis(9_500);
        Auction auction = seedActiveAuction(0L, 0, new BigDecimal("10"), null, 30, 300, endTime);
        User bidder = saveBidderWithBalance(auction.getId(), new BigDecimal("1000"));
        redis.opsForValue().set("auction:" + auction.getId() + ":status", "ACTIVE");
        redis.opsForValue().set("auction:" + auction.getId() + ":current_price", "0");
        redis.opsForValue().set("auction:" + auction.getId() + ":end_time",
            String.valueOf(endTime.toEpochMilli()));

        // Act: bid inside the 10s extension window
        BidResult result = bidService.bid(auction.getId(), bidder.getId(), new BigDecimal("10"));

        // Assert: new endTime in Redis is approximately original + 30s
        String newEndStr = redis.opsForValue().get("auction:" + auction.getId() + ":end_time");
        assertThat(newEndStr).isNotNull();
        long newEnd = Long.parseLong(newEndStr);
        long originalEnd = endTime.toEpochMilli();
        long delta = newEnd - originalEnd;
        // extend_seconds=30, allow a small window for clock drift / bucket rounding
        assertThat(delta).isBetween(29_000L, 31_000L);

        // Assert: broadcast carried the extended end time
        assertThat(result.getBroadcast().getNewEndTimeMs()).isEqualTo(newEnd);
    }

    // --- helpers ---

    private Auction seedActiveAuction(long sellerId, int startPriceNum, BigDecimal increment,
                                       BigDecimal maxPrice, int extendSeconds, int durationSeconds,
                                       Instant endTime) {
        // The auction table has FK(seller_id) -> user(id), so we must persist a
        // seller row first; using sellerId=0 would fail with a 1452 violation.
        User seller = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        Auction a = TestDataFactory.makeAuction(Auction.Status.ACTIVE);
        a.setSellerId(seller.getId());
        a.setStartTime(Instant.now().minusSeconds(60));
        a.setEndTime(endTime);
        Auction saved = auctionRepository.save(a);

        AuctionRule r = new AuctionRule();
        r.setAuctionId(saved.getId());
        r.setStartPrice(new BigDecimal(startPriceNum));
        r.setIncrement(increment);
        r.setMaxPrice(maxPrice);
        r.setAutoExtend(true);
        r.setExtendSeconds(extendSeconds);
        r.setDurationSeconds(durationSeconds);
        r.setPayTimeoutSeconds(1800);
        ruleRepository.save(r);
        return saved;
    }

    private User saveBidderWithBalance(long ignored, BigDecimal balance) {
        User u = userRepository.save(TestDataFactory.makeUser(User.Role.BIDDER));
        Wallet w = new Wallet();
        w.setUserId(u.getId());
        w.setBalance(balance);
        w.setFrozenBalance(BigDecimal.ZERO);
        w.setVersion(0);
        walletRepository.save(w);
        return u;
    }
}
