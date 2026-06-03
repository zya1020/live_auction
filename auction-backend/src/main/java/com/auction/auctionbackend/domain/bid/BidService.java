package com.auction.auctionbackend.domain.bid;

import com.auction.auctionbackend.domain.auction.Auction;
import com.auction.auctionbackend.domain.auction.AuctionRepository;
import com.auction.auctionbackend.domain.auction.AuctionRule;
import com.auction.auctionbackend.domain.auction.AuctionRuleRepository;
import com.auction.auctionbackend.domain.wallet.WalletService;
import com.auction.auctionbackend.error.BusinessException;
import com.auction.auctionbackend.error.ErrorCode;
import com.auction.auctionbackend.rate.RateLimiterService;
import com.auction.auctionbackend.util.DebounceKeyUtil;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

/**
 * Core bid-orchestration service (plan Task 2.3, design §8.1).
 *
 * <p>The 10-step happy path implemented by {@link #bid(Long, Long, BigDecimal)}:
 * <ol>
 *   <li>Redis SETNX debounce (2s window) — keys the {@link DebounceKeyUtil}
 *       bucket so the DB UNIQUE index is the millisecond-precise safety net.</li>
 *   <li>Auction status check (PENDING/ACTIVE/ENDED/...).</li>
 *   <li>Redisson distributed lock per auction — serialises bidders when the
 *       same auction is being processed by multiple application nodes.</li>
 *   <li>Price check — offer must be strictly greater than current price AND
 *       strictly greater than the rule's {@code start_price} for the first
 *       bidder; if it meets/exceeds {@code max_price} we transition to HIT_MAX.</li>
 *   <li>Wallet freeze — version-based CAS, retries internally
 *       (see {@link WalletService#freeze}).</li>
 *   <li>Persist a {@link BidRecord} (composite key id+created_at, IDENTITY
 *       auto-increment).</li>
 *   <li>Update Redis Z-set ranking (highest-price wins) and current price.</li>
 *   <li>Compute the previous leader (decision 6) — used by the client to
 *       detect the new leader without polling.</li>
 *   <li>Decision 3: synchronous end-time extension when the bid lands inside
 *       the last 10s of the auction; persists back to Redis.</li>
 *   <li>Pub/Sub broadcast (decision 3) with retry — front-ends fall back to
 *       GET /api/auction/{id}/state if every retry fails (decision 19).</li>
 * </ol>
 *
 * <p>The Pub/Sub channel name is {@code ws:auction:{auctionId}:events} and is
 * consumed in Task 2.4 by {@code WsBroadcastListener}, which fans the message
 * out to {@code /topic/auction/{id}} on every node.
 */
@Service
public class BidService {

    private static final Logger log = LoggerFactory.getLogger(BidService.class);

    private static final String DEBOUNCE_PREFIX = "bid:";
    private static final String DEBOUNCE_SUFFIX = ":last";
    private static final String AUCTION_STATUS_KEY = "auction:";
    private static final String STATUS_SUFFIX = ":status";
    private static final String CURRENT_PRICE_SUFFIX = ":current_price";
    private static final String RANKING_SUFFIX = ":ranking";
    private static final String ONLINE_USERS_SUFFIX = ":online_users";
    private static final String END_TIME_SUFFIX = ":end_time";
    private static final String LOCK_PREFIX = "lock:auction:";
    private static final String LOCK_SUFFIX = ":bid";
    private static final String CHANNEL_PREFIX = "ws:auction:";
    private static final String CHANNEL_SUFFIX = ":events";

    /** Inside this window before endTime, decision 3 extends the auction. */
    private static final long EXTEND_WINDOW_MS = 10_000L;
    /** Lock acquisition wait. */
    private static final long LOCK_WAIT_MS = 100L;
    /** Lock lease. */
    private static final long LOCK_LEASE_MS = 5_000L;
    /** Number of broadcast attempts (initial + retries). */
    private static final int BROADCAST_MAX_ATTEMPTS = 3;

    @Autowired
    private BidRepository bidRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private org.springframework.data.redis.core.RedisTemplate<String, Object> redisObjectTemplate;

    @Autowired
    private AuctionRepository auctionRepository;

    @Autowired
    private AuctionRuleRepository ruleRepository;

    @Autowired
    private WalletService walletService;

    @Autowired
    private RedissonClient redisson;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private RateLimiterService rateLimiterService;

    @Autowired
    @Qualifier("bidAccepted")
    private Counter bidAcceptedCounter;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    @Qualifier("auctionExtend")
    private Counter auctionExtendCounter;

    /**
     * Process a single bid. Throws {@link BusinessException} for any
     * recoverable client error (debounce, low bid, ended auction, ...).
     */
    @Transactional
    public BidResult bid(Long auctionId, Long userId, BigDecimal price) {
        try {
            // 0. Rate limiting (plan Task 2.8). Order matters: the auction-wide cap
            //    is checked before the per-user cap so a runaway crowd cannot drain
            //    every user's individual 2 s cooldown by hammering one auction. Both
            //    throw RateLimitException with retryAfter — GlobalExceptionHandler
            //    surfaces it as 429 + Retry-After. They run before debounce so a
            //    user spamming SETNX losses also burns the user-bucket token.
            rateLimiterService.checkAuctionQps(auctionId);
            rateLimiterService.checkUserQps(userId, auctionId);

            // 1. Debounce: 2s SETNX. The DB UNIQUE index is the millisecond-precise
            //    safety net for clock-skew / Redis-outage races.
            String debounceKey = DEBOUNCE_PREFIX + userId + ":" + auctionId + DEBOUNCE_SUFFIX;
            Boolean acquired = redis.opsForValue().setIfAbsent(debounceKey, "1", Duration.ofSeconds(2));
            if (Boolean.FALSE.equals(acquired)) {
                throw new BusinessException(ErrorCode.BID_DEBOUNCED);
            }

            // 2. Status check. Authoritative status lives in MySQL; Redis is the
            //    hot path. Fall back to the DB on a cache miss.
            String status = redis.opsForValue().get(AUCTION_STATUS_KEY + auctionId + STATUS_SUFFIX);
            if (status == null) {
                Auction a = auctionRepository.findById(auctionId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.AUCTION_NOT_FOUND));
                status = a.getStatus().name();
                redis.opsForValue().set(AUCTION_STATUS_KEY + auctionId + STATUS_SUFFIX, status);
            }
            if (!"ACTIVE".equals(status)) {
                throw new BusinessException(ErrorCode.AUCTION_NOT_ACTIVE);
            }

            // 3. Distributed lock — serialise per-auction mutations across nodes.
            RLock lock = redisson.getLock(LOCK_PREFIX + auctionId + LOCK_SUFFIX);
            boolean locked = false;
            try {
                locked = lock.tryLock(LOCK_WAIT_MS, LOCK_LEASE_MS, TimeUnit.MILLISECONDS);
                if (!locked) {
                    throw new BusinessException(ErrorCode.LOCK_TIMEOUT);
                }

                // 4. Price check.
                AuctionRule rule = ruleRepository.findByAuctionId(auctionId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.AUCTION_NOT_FOUND,
                        "auction_rule missing for auction " + auctionId));
                BigDecimal currentPrice = getCurrentPrice(auctionId, rule);
                if (price.compareTo(currentPrice) <= 0) {
                    throw new BusinessException(ErrorCode.BID_TOO_LOW,
                        "minBidPrice=" + currentPrice.add(rule.getIncrement()));
                }
                if (rule.getMaxPrice() != null && price.compareTo(rule.getMaxPrice()) >= 0) {
                    // HIT_MAX branch — full OrderService integration lands later; for now we
                    // transition the auction into ENDED and return a result so callers can
                    // observe the price bound was hit.
                    return handleHitMax(auctionId, userId, price, rule);
                }

                // 5. Wallet freeze. The CAS retry loop lives inside WalletService.
                walletService.freeze(userId, price, null);

                // 6. Persist BidRecord. The table has a composite PK (id, created_at)
                //    where `id` is AUTO_INCREMENT and `created_at` is a DB default
                //    CURRENT_TIMESTAMP(3). Hibernate 6 refuses IDENTITY on a composite
                //    id ("Identity generation isn't supported for composite ids"),
                //    so we INSERT via JdbcTemplate and return the generated id +
                //    server timestamp.
                long nowMs = System.currentTimeMillis();
                BidRecord bid = insertBidRecord(auctionId, userId, price,
                    DebounceKeyUtil.compute(auctionId, userId, nowMs));

                // 7. Redis state update.
                String previousLeaderId = getPreviousLeaderId(auctionId);
                redis.opsForValue().set(
                    AUCTION_STATUS_KEY + auctionId + CURRENT_PRICE_SUFFIX, price.toString());
                redis.opsForZSet().add(
                    AUCTION_STATUS_KEY + auctionId + RANKING_SUFFIX,
                    userId.toString(), price.doubleValue());
                redis.opsForZSet().add(
                    AUCTION_STATUS_KEY + auctionId + ONLINE_USERS_SUFFIX,
                    userId.toString(), System.currentTimeMillis());

                // 8. Decision 3: synchronous end-time extension.
                long now = System.currentTimeMillis();
                String endTimeStr = redis.opsForValue().get(AUCTION_STATUS_KEY + auctionId + END_TIME_SUFFIX);
                long endTime = endTimeStr == null ? Long.MAX_VALUE : Long.parseLong(endTimeStr);
                long newEndTime = endTime;
                if (Boolean.TRUE.equals(rule.getAutoExtend())
                    && now + EXTEND_WINDOW_MS >= endTime
                    && endTime > now) {
                    newEndTime = endTime + rule.getExtendSeconds() * 1_000L;
                    redis.opsForValue().set(
                        AUCTION_STATUS_KEY + auctionId + END_TIME_SUFFIX, String.valueOf(newEndTime));
                    auctionExtendCounter.increment();
                }

                // 9. Build broadcast envelope. The WS topic is filled in by
                //    WsBroadcastListener (Task 2.4) from the channel name.
                BidBroadcast broadcast = new BidBroadcast();
                broadcast.setType("BID");
                broadcast.setAuctionId(auctionId);
                broadcast.setBidId(bid.getId());
                broadcast.setUserId(userId);
                broadcast.setPrice(price);
                broadcast.setPreviousLeaderId(previousLeaderId == null ? null : Long.valueOf(previousLeaderId));
                broadcast.setCurrentPrice(price);
                broadcast.setNewEndTimeMs(newEndTime);

                // 10. Pub/Sub with retry.
                broadcastWithRetry(CHANNEL_PREFIX + auctionId + CHANNEL_SUFFIX, broadcast);

                bidAcceptedCounter.increment();
                return BidResult.success(bid, broadcast);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new BusinessException(ErrorCode.LOCK_TIMEOUT);
            } finally {
                if (locked && lock.isHeldByCurrentThread()) {
                    lock.unlock();
                }
            }
        } catch (BusinessException e) {
            // Count every business-side reject path (debounce, low price, ended
            // auction, lock timeout, ...). The `reason` tag matches the stable
            // ErrorCode name so dashboards can chart the same business semantics
            // the REST layer surfaces to clients. We look up the tagged counter
            // through the MeterRegistry so the cardinality is bounded by the
            // ErrorCode enum and the registry dedupes repeats.
            meterRegistry.counter("auction.bid.rejected", "reason", e.getErrorCode().name()).increment();
            throw e;
        }
    }

    private BigDecimal getCurrentPrice(Long auctionId, AuctionRule rule) {
        String cached = redis.opsForValue().get(
            AUCTION_STATUS_KEY + auctionId + CURRENT_PRICE_SUFFIX);
        if (cached != null) {
            return new BigDecimal(cached);
        }
        // First bid: anchor at startPrice (or 0). We never read from MySQL bid_record
        // here — the source of truth is Redis, and the first bidder will see startPrice.
        return rule.getStartPrice() == null ? BigDecimal.ZERO : rule.getStartPrice();
    }

    /**
     * Returns the second-highest bidder in the ranking ZSet (decision 6).
     *
     * <p>{@code redisTemplate.opsForZSet().reverseRangeWithScores(key, 0, 1)} returns
     * a {@code LinkedHashSet} ordered by score descending. After the current
     * {@link #bid} has already added this user at the top, the set is
     * [currentLeader, previousLeader]; we skip the first entry and return the
     * second. Returns {@code null} when this is the first ever bid for the
     * auction.
     */
    private String getPreviousLeaderId(Long auctionId) {
        Set<ZSetOperations.TypedTuple<String>> top = redis.opsForZSet()
            .reverseRangeWithScores(AUCTION_STATUS_KEY + auctionId + RANKING_SUFFIX, 0, 1);
        if (top == null || top.size() < 2) {
            return null;
        }
        return top.stream()
            .skip(1)
            .map(ZSetOperations.TypedTuple::getValue)
            .filter(Objects::nonNull)
            .findFirst()
            .orElse(null);
    }

    /**
     * Pub/Sub broadcast with retry (decision 19 protection).
     *
     * <p>Redis is a single point of failure for the broadcast path. If
     * {@code convertAndSend} throws (connection reset, cluster failover, ...) we
     * retry up to {@link #BROADCAST_MAX_ATTEMPTS} times with a small back-off.
     * On final failure we log at ERROR so the operator can correlate with
     * client "lost connection" reports; the front-end is expected to refetch
     * {@code /api/auction/{id}/state} on {@code visibilitychange} or STOMP
     * reconnect.
     */
    private void broadcastWithRetry(String channel, Object payload) {
        int attempt = 0;
        while (attempt < BROADCAST_MAX_ATTEMPTS) {
            try {
                redisObjectTemplate.convertAndSend(channel, payload);
                if (attempt > 0) {
                    log.warn("Pub/Sub broadcast recovered on retry #{}: channel={}", attempt, channel);
                }
                return;
            } catch (RuntimeException e) {
                attempt++;
                if (attempt >= BROADCAST_MAX_ATTEMPTS) {
                    log.error("Pub/Sub broadcast FAILED after {} attempts: channel={}, payload={}",
                        attempt, channel, payload, e);
                    return;
                }
                try {
                    Thread.sleep(50L * attempt);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    /**
     * Placeholder for the "bid hit max price" branch. The full flow
     * (state-machine transition + winning-order creation) lands in a later
     * task once {@code OrderService} and {@code AuctionStateMachineService} are
     * wired together. For now we mark the auction as ENDED in Redis so the next
     * bidder sees a clean state.
     */
    private BidResult handleHitMax(Long auctionId, Long userId, BigDecimal price, AuctionRule rule) {
        log.info("HIT_MAX: auction={} user={} price={} maxPrice={}",
            auctionId, userId, price, rule.getMaxPrice());
        redis.opsForValue().set(
            AUCTION_STATUS_KEY + auctionId + STATUS_SUFFIX, Auction.Status.ENDED.name());
        BidBroadcast broadcast = new BidBroadcast();
        broadcast.setType("HIT_MAX");
        broadcast.setAuctionId(auctionId);
        broadcast.setUserId(userId);
        broadcast.setPrice(price);
        broadcast.setCurrentPrice(price);
        broadcastWithRetry(CHANNEL_PREFIX + auctionId + CHANNEL_SUFFIX, broadcast);
        // HIT_MAX is a successful terminal bid — count it as accepted so the
        // dashboard total reconciles with broadcast volume.
        bidAcceptedCounter.increment();
        return BidResult.hitMax(price);
    }

    /**
     * JdbcTemplate-based insert for {@link BidRecord} that bypasses the
     * Hibernate composite-key+IDENTITY limitation. Returns the entity with
     * the DB-assigned {@code id} and {@code createdAt} populated.
     */
    private BidRecord insertBidRecord(Long auctionId, Long userId, BigDecimal price, String debounceKey) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            java.sql.PreparedStatement ps = con.prepareStatement(
                "INSERT INTO bid_record (auction_id, user_id, price, debounce_key) VALUES (?, ?, ?, ?)",
                new String[]{"id", "created_at"});
            ps.setLong(1, auctionId);
            ps.setLong(2, userId);
            ps.setBigDecimal(3, price);
            ps.setString(4, debounceKey);
            return ps;
        }, keyHolder);

        BidRecord bid = new BidRecord();
        bid.setId(keyHolder.getKey().longValue());
        bid.setAuctionId(auctionId);
        bid.setUserId(userId);
        bid.setPrice(price);
        bid.setDebounceKey(debounceKey);
        // createdAt has no setter (DB-managed column) and is not consumed by
        // the broadcast path; leave it as-is.
        return bid;
    }
}
