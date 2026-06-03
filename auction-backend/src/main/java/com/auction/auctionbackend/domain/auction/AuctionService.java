package com.auction.auctionbackend.domain.auction;

import com.auction.auctionbackend.domain.auction.dto.AuctionResponse;
import com.auction.auctionbackend.domain.auction.dto.CreateAuctionRequest;
import com.auction.auctionbackend.domain.auction.dto.ModifyAuctionRequest;
import com.auction.auctionbackend.domain.auction.statemachine.AuctionStateMachineService;
import com.auction.auctionbackend.error.BusinessException;
import com.auction.auctionbackend.error.ErrorCode;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Service
public class AuctionService {

    @Autowired AuctionRepository auctionRepository;
    @Autowired AuctionRuleRepository ruleRepository;
    @Autowired AuctionStateMachineService stateMachineService;
    @Autowired RedissonClient redisson;
    @Autowired StringRedisTemplate redis;

    @Transactional
    public AuctionResponse create(Long sellerId, CreateAuctionRequest req) {
        Auction a = new Auction();
        a.setSellerId(sellerId);
        a.setTitle(req.title());
        a.setCoverUrl(req.coverUrl());
        a.setDescription(req.description());
        a.setLiveStreamUrl(req.liveStreamUrl());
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

    /**
     * Host-driven cancel: PENDING/ACTIVE → CANCELLED. Performs the full side-
     * effect chain (lock, state machine, Redis cleanup). The actual frozen-
     * balance release is delegated to {@code AuctionEventListener.onCancelled}
     * via the {@code AuctionCancelledEvent} published by the state machine.
     *
     * <p>Single-responsibility split: this method owns the orchestration
     * (ownership check, lock, state transition, Redis cleanup); the event
     * listener owns the bid-level unfreeze so other publishers (admin tools,
     * future automation) get the same wallet release for free.</p>
     *
     * <p>Lock pattern mirrors Task 3.1 ({@code tryLock(0, 5_000, MS)}): no
     * wait, 5 s lease. If the same auction is being cancelled concurrently
     * the loser raises {@link ErrorCode#LOCK_TIMEOUT} instead of double-
     * spending the unfreeze path.</p>
     */
    @Transactional
    public void cancel(Long currentUserId, Long auctionId, String reason) {
        Auction a = auctionRepository.findById(auctionId)
            .orElseThrow(() -> new BusinessException(ErrorCode.AUCTION_NOT_FOUND));
        if (!a.getSellerId().equals(currentUserId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "非拍卖发起人");
        }
        if (a.getStatus() != Auction.Status.ACTIVE && a.getStatus() != Auction.Status.PENDING) {
            throw new BusinessException(ErrorCode.AUCTION_ENDED, "当前状态不可取消");
        }

        RLock lock = redisson.getLock("lock:auction:" + auctionId + ":cancel");
        boolean acquired = false;
        try {
            acquired = lock.tryLock(0, 5_000, TimeUnit.MILLISECONDS);
            if (!acquired) {
                throw new BusinessException(ErrorCode.LOCK_TIMEOUT);
            }

            // CAS: re-read status inside the lock so a concurrent path that
            // slipped past the outer check (e.g. a timer firing END at the
            // same instant) does not let us transition from a terminal state.
            Auction fresh = auctionRepository.findById(auctionId).orElseThrow();
            if (fresh.getStatus() != Auction.Status.ACTIVE
                    && fresh.getStatus() != Auction.Status.PENDING) {
                throw new BusinessException(ErrorCode.AUCTION_ENDED);
            }

            // Drive the state machine. The change listener persists the new
            // status (and sets actualEndTime now that we extended its check
            // to include CANCELLED), removes the id from the auction:active
            // Z-set, and publishes AuctionCancelledEvent — which the
            // AuctionEventListener consumes to unfreeze every bid.
            stateMachineService.sendEvent(auctionId, Auction.Event.CANCEL);

            // Cleanup the per-auction Redis hot keys so subsequent reads
            // (current price, ranking, end time) don't serve stale data
            // for an auction that no longer exists in the active set.
            try {
                redis.delete("auction:" + auctionId + ":current_price");
                redis.delete("auction:" + auctionId + ":ranking");
                redis.delete("auction:" + auctionId + ":end_time");
                redis.opsForZSet().remove("auction:active", auctionId.toString());
            } catch (RuntimeException redisErr) {
                // Redis cleanup is best-effort; the auction is already
                // terminal in MySQL. Surface a warning but don't undo the
                // cancel — the next sweep / rehydrate will repair it.
                org.slf4j.LoggerFactory.getLogger(AuctionService.class)
                    .warn("Redis cleanup after cancel of {} failed: {}",
                        auctionId, redisErr.getMessage());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.LOCK_TIMEOUT);
        } finally {
            if (acquired) lock.unlock();
        }
    }
}
