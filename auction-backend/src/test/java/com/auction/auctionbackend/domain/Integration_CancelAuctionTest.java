package com.auction.auctionbackend.domain;

import com.auction.auctionbackend.domain.auction.Auction;
import com.auction.auctionbackend.domain.auction.AuctionRepository;
import com.auction.auctionbackend.domain.auction.AuctionService;
import com.auction.auctionbackend.domain.bid.BidRepository;
import com.auction.auctionbackend.domain.user.User;
import com.auction.auctionbackend.domain.user.UserRepository;
import com.auction.auctionbackend.domain.wallet.Wallet;
import com.auction.auctionbackend.domain.wallet.WalletRepository;
import com.auction.auctionbackend.error.BusinessException;
import com.auction.auctionbackend.testsupport.AbstractIntegrationTest;
import com.auction.auctionbackend.testsupport.TestDataFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

class Integration_CancelAuctionTest extends AbstractIntegrationTest {

    @Autowired AuctionService auctionService;
    @Autowired UserRepository userRepository;
    @Autowired AuctionRepository auctionRepository;
    @Autowired WalletRepository walletRepository;
    @Autowired BidRepository bidRepository;
    @Autowired JdbcTemplate jdbc;

    @Test
    void cancel_active_unfreezes_all_bids() {
        User host = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        User bidder = userRepository.save(TestDataFactory.makeUser(User.Role.BIDDER));
        Wallet w = TestDataFactory.makeWallet(bidder.getId(), "100");
        walletRepository.save(w);

        Auction a = TestDataFactory.makeAuction(Auction.Status.ACTIVE);
        a.setSellerId(host.getId());
        auctionRepository.save(a);

        auctionService.cancel(host.getId(), a.getId(), "异常下架");

        Auction reloaded = auctionRepository.findById(a.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(Auction.Status.CANCELLED);
        Wallet wallet = walletRepository.findById(bidder.getId()).orElseThrow();
        assertThat(wallet.getFrozenBalance()).isEqualByComparingTo("0");
    }

    @Test
    void cancel_non_owner_throws_40302() {
        User host = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        User other = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        Auction a = TestDataFactory.makeAuction(Auction.Status.PENDING);
        a.setSellerId(host.getId());
        auctionRepository.save(a);

        assertThatThrownBy(() -> auctionService.cancel(other.getId(), a.getId(), "hijack"))
            .isInstanceOf(BusinessException.class)
            .extracting("errorCode.code").isEqualTo(40302);
    }

    /**
     * Exercises the full unfreeze path: a pre-existing bid row forces the
     * {@code AuctionEventListener.onCancelled} loop to actually call
     * {@code walletService.unfreeze}. We bypass the JPA save for the bid
     * because {@code BidRecord} uses a composite PK with one
     * {@code @GeneratedValue} field, which Hibernate refuses; a native
     * insert via {@link JdbcTemplate} is the cleanest workaround that
     * still exercises the real unfreeze code path.
     */
    @Test
    void cancel_with_existing_bid_releases_frozen_balance() {
        User host = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        User bidder = userRepository.save(TestDataFactory.makeUser(User.Role.BIDDER));
        Wallet w = TestDataFactory.makeWallet(bidder.getId(), "100");
        walletRepository.save(w);

        Auction a = TestDataFactory.makeAuction(Auction.Status.ACTIVE);
        a.setSellerId(host.getId());
        auctionRepository.save(a);

        // Pre-freeze the wallet by hand to model a bidder who lost an
        // active auction, then insert a matching bid row directly via SQL.
        Wallet preFreeze = walletRepository.findById(bidder.getId()).orElseThrow();
        preFreeze.setBalance(new BigDecimal("70"));
        preFreeze.setFrozenBalance(new BigDecimal("30"));
        walletRepository.save(preFreeze);

        String debounceKey = "test-" + UUID.randomUUID();
        jdbc.update("INSERT INTO bid_record " +
                "(auction_id, user_id, price, debounce_key, created_at) " +
                "VALUES (?, ?, ?, ?, ?)",
            a.getId(), bidder.getId(), new BigDecimal("30"),
            debounceKey, Instant.now());

        auctionService.cancel(host.getId(), a.getId(), "异常下架");

        Auction reloaded = auctionRepository.findById(a.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(Auction.Status.CANCELLED);
        Wallet wallet = walletRepository.findById(bidder.getId()).orElseThrow();
        assertThat(wallet.getFrozenBalance()).isEqualByComparingTo("0");
        assertThat(wallet.getBalance()).isEqualByComparingTo("100");
    }
}
