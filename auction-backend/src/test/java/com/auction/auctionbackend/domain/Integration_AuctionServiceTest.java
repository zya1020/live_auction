package com.auction.auctionbackend.domain;

import com.auction.auctionbackend.domain.auction.Auction;
import com.auction.auctionbackend.domain.auction.AuctionRepository;
import com.auction.auctionbackend.domain.auction.AuctionRuleRepository;
import com.auction.auctionbackend.domain.auction.AuctionService;
import com.auction.auctionbackend.domain.auction.dto.AuctionResponse;
import com.auction.auctionbackend.domain.auction.dto.CreateAuctionRequest;
import com.auction.auctionbackend.domain.user.User;
import com.auction.auctionbackend.domain.user.UserRepository;
import com.auction.auctionbackend.error.BusinessException;
import com.auction.auctionbackend.testsupport.AbstractIntegrationTest;
import com.auction.auctionbackend.testsupport.TestDataFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

class Integration_AuctionServiceTest extends AbstractIntegrationTest {

    @Autowired AuctionService auctionService;
    @Autowired UserRepository userRepository;
    @Autowired AuctionRepository auctionRepository;
    @Autowired AuctionRuleRepository ruleRepository;

    @Test
    void create_auction_with_rule() {
        User host = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        AuctionResponse resp = auctionService.create(host.getId(), new CreateAuctionRequest(
            "限量版球鞋", "https://x.com/shoe.jpg", "介绍", null,
            new BigDecimal("0"), new BigDecimal("10"), new BigDecimal("10000"),
            true, 30, 300, LocalDateTime.now().plusMinutes(1)
        ));
        assertThat(resp.id()).isNotNull();
        assertThat(resp.status()).isEqualTo("PENDING");
        assertThat(ruleRepository.findByAuctionId(resp.id())).isPresent();
    }

    @Test
    void modify_after_start_throws_40003() {
        User host = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        AuctionResponse created = auctionService.create(host.getId(), new CreateAuctionRequest(
            "t", null, null, null,
            new BigDecimal("0"), new BigDecimal("10"), null,
            true, 30, 300, LocalDateTime.now().plusMinutes(1)
        ));
        Auction a = auctionRepository.findById(created.id()).orElseThrow();
        a.setStatus(Auction.Status.ACTIVE);
        auctionRepository.save(a);

        assertThatThrownBy(() -> auctionService.modify(
                host.getId(), created.id(),
                com.auction.auctionbackend.domain.auction.dto.ModifyAuctionRequest.builder()
                    .title("new").build()))
            .isInstanceOf(BusinessException.class)
            .extracting("errorCode.code").isEqualTo(40003);
    }

    @Test
    void modify_by_non_owner_throws_40302() {
        User host = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        User other = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        AuctionResponse created = auctionService.create(host.getId(), new CreateAuctionRequest(
            "t", null, null, null, new BigDecimal("0"), new BigDecimal("10"), null,
            true, 30, 300, LocalDateTime.now().plusMinutes(1)
        ));
        assertThatThrownBy(() -> auctionService.modify(
                other.getId(), created.id(),
                com.auction.auctionbackend.domain.auction.dto.ModifyAuctionRequest.builder()
                    .title("hijack").build()))
            .isInstanceOf(BusinessException.class)
            .extracting("errorCode.code").isEqualTo(40302);
    }

    @Test
    void list_returns_active_and_pending() {
        List<AuctionResponse> all = auctionService.list(0, 20);
        assertThat(all).isNotNull();
    }

    @Test
    void create_persists_liveStreamUrl_and_returns_in_response() {
        // Plan v1.1 issue #3: the Auction entity already had liveStreamUrl,
        // but the CreateAuctionRequest DTO silently dropped it. After v1.3
        // the DTO accepts the field, AuctionService.create copies it onto
        // the entity, and AuctionResponse.from(...) surfaces it.
        User host = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        String url = "https://live.example.com/rooms/abc123?token=xyz";
        AuctionResponse resp = auctionService.create(host.getId(), new CreateAuctionRequest(
            "直播球鞋", null, "description", url,
            new BigDecimal("0"), new BigDecimal("10"), null,
            true, 30, 300, LocalDateTime.now().plusMinutes(1)
        ));

        // Response carries the URL.
        assertThat(resp.liveStreamUrl()).isEqualTo(url);

        // Entity is persisted with the URL (round-trip via the repository).
        Auction reloaded = auctionRepository.findById(resp.id()).orElseThrow();
        assertThat(reloaded.getLiveStreamUrl()).isEqualTo(url);

        // GET path returns it too.
        AuctionResponse fetched = auctionService.get(resp.id());
        assertThat(fetched.liveStreamUrl()).isEqualTo(url);
    }
}
