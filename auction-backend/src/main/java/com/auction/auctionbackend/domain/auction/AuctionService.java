package com.auction.auctionbackend.domain.auction;

import com.auction.auctionbackend.domain.auction.dto.AuctionResponse;
import com.auction.auctionbackend.domain.auction.dto.CreateAuctionRequest;
import com.auction.auctionbackend.domain.auction.dto.ModifyAuctionRequest;
import com.auction.auctionbackend.error.BusinessException;
import com.auction.auctionbackend.error.ErrorCode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class AuctionService {

    @Autowired AuctionRepository auctionRepository;
    @Autowired AuctionRuleRepository ruleRepository;

    @Transactional
    public AuctionResponse create(Long sellerId, CreateAuctionRequest req) {
        Auction a = new Auction();
        a.setSellerId(sellerId);
        a.setTitle(req.title());
        a.setCoverUrl(req.coverUrl());
        a.setDescription(req.description());
        a.setStatus(Auction.Status.PENDING);
        a.setStartTime(req.startTime().toInstant(ZoneOffset.UTC));
        a.setEndTime(req.startTime().plusSeconds(req.durationSeconds()).toInstant(ZoneOffset.UTC));
        a.setRelistCount(0);
        a = auctionRepository.save(a);

        AuctionRule r = new AuctionRule();
        r.setAuctionId(a.getId());
        r.setStartPrice(req.startPrice());
        r.setIncrement(req.increment());
        r.setMaxPrice(req.maxPrice());
        r.setAutoExtend(req.autoExtend() == null ? true : req.autoExtend());
        r.setExtendSeconds(req.extendSeconds() == null ? 30 : req.extendSeconds());
        r.setDurationSeconds(req.durationSeconds());
        r.setPayTimeoutSeconds(1800);
        ruleRepository.save(r);

        return AuctionResponse.from(a, r);
    }

    @Transactional
    public AuctionResponse modify(Long currentUserId, Long auctionId, ModifyAuctionRequest req) {
        Auction a = auctionRepository.findById(auctionId)
            .orElseThrow(() -> new BusinessException(ErrorCode.AUCTION_NOT_FOUND));
        if (!a.getSellerId().equals(currentUserId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "非拍卖发起人");
        }
        if (a.getStatus() != Auction.Status.PENDING) {
            throw new BusinessException(ErrorCode.AUCTION_NOT_ACTIVE, "已开始或已结束的拍卖不可修改");
        }
        if (req.title() != null) a.setTitle(req.title());
        if (req.coverUrl() != null) a.setCoverUrl(req.coverUrl());
        if (req.description() != null) a.setDescription(req.description());
        if (req.startTime() != null) {
            a.setStartTime(req.startTime().toInstant(ZoneOffset.UTC));
            a.setEndTime(req.startTime().plusSeconds(
                ruleRepository.findByAuctionId(a.getId())
                    .orElseThrow().getDurationSeconds()).toInstant(ZoneOffset.UTC));
        }
        auctionRepository.save(a);

        if (req.maxPrice() != null) {
            AuctionRule r = ruleRepository.findByAuctionId(a.getId()).orElseThrow();
            r.setMaxPrice(req.maxPrice());
            ruleRepository.save(r);
            return AuctionResponse.from(a, r);
        }
        return AuctionResponse.from(a, ruleRepository.findByAuctionId(a.getId()).orElse(null));
    }

    public AuctionResponse get(Long auctionId) {
        Auction a = auctionRepository.findById(auctionId)
            .orElseThrow(() -> new BusinessException(ErrorCode.AUCTION_NOT_FOUND));
        AuctionRule r = ruleRepository.findByAuctionId(auctionId).orElse(null);
        return AuctionResponse.from(a, r);
    }

    public List<AuctionResponse> list(int page, int size) {
        return auctionRepository.findAll().stream()
            .skip((long) page * size)
            .limit(size)
            .map(a -> AuctionResponse.from(a, ruleRepository.findByAuctionId(a.getId()).orElse(null)))
            .collect(Collectors.toList());
    }
}
