package com.auction.auctionbackend.domain.auction;

import com.auction.auctionbackend.domain.auction.statemachine.AuctionStateMachineService;
import com.auction.auctionbackend.domain.user.User;
import com.auction.auctionbackend.domain.user.UserRepository;
import com.auction.auctionbackend.testsupport.AbstractIntegrationTest;
import com.auction.auctionbackend.testsupport.TestDataFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for the auction state machine (Task 1.4). Verifies that the
 * state machine, configured with mutually exclusive END guards, correctly
 * drives the persisted {@link Auction.Status} on disk after each event.
 *
 * <p>Two happy-path scenarios from the plan:
 * <ol>
 *   <li>{@code pending_to_active_on_start} — START event transitions PENDING → ACTIVE.</li>
 *   <li>{@code active_to_ended_on_end_with_bid} — END event with at least one bid
 *       transitions ACTIVE → ENDED (the {@code hasAnyBid} guard selects the
 *       ENDED branch, not the UNSOLD branch).</li>
 * </ol>
 *
 * <p>Note: we seed the bid via raw JDBC because {@code BidRecord} has a composite
 * PK (id + created_at, partitioned by created_at) and Hibernate does not support
 * IDENTITY generation with composite keys. Task 1.6 will add a proper
 * {@code BidService} that handles this through the bidding code path.</p>
 */
class Integration_AuctionStateMachineTest extends AbstractIntegrationTest {

    @Autowired
    AuctionStateMachineService sm;

    @Autowired
    AuctionRepository auctionRepository;

    @Autowired
    UserRepository userRepository;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void pending_to_active_on_start() {
        User seller = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        Auction a = TestDataFactory.makeAuction(Auction.Status.PENDING);
        a.setSellerId(seller.getId());
        auctionRepository.save(a);

        sm.sendEvent(a.getId(), Auction.Event.START);

        Auction reloaded = auctionRepository.findById(a.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(Auction.Status.ACTIVE);
    }

    @Test
    void active_to_ended_on_end_with_bid() {
        User seller = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        Auction a = TestDataFactory.makeAuction(Auction.Status.ACTIVE);
        a.setSellerId(seller.getId());
        auctionRepository.save(a);

        // Seed a single bid so the END guard picks the ENDED branch.
        seedBid(a.getId(), seller.getId(), "10.00");

        sm.sendEvent(a.getId(), Auction.Event.END);

        Auction reloaded = auctionRepository.findById(a.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(Auction.Status.ENDED);
    }

    private void seedBid(Long auctionId, Long userId, String price) {
        jdbc.update(
            "INSERT INTO bid_record " +
            "  (auction_id, user_id, price, debounce_key) " +
            "VALUES (?, ?, ?, ?)",
            auctionId, userId, new java.math.BigDecimal(price),
            "seed-" + System.nanoTime());
    }
}
