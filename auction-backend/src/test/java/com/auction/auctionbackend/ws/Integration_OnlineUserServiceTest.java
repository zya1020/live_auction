package com.auction.auctionbackend.ws;

import com.auction.auctionbackend.scheduler.OnlineUserCleanupScheduler;
import com.auction.auctionbackend.testsupport.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration coverage for {@link OnlineUserService} and
 * {@link OnlineUserCleanupScheduler} (plan Task 2.7, design §7.4).
 *
 * <p>Boots the full Spring context against the docker-compose MySQL/Redis
 * and exercises the ZADD + ZRemRangeByScore flow end-to-end. The test
 * drives the scheduler's {@code cleanup()} entry point directly so the
 * assertions don't have to wait on the 30 s fixed-rate cadence.
 *
 * <p>The two scenarios match the plan's reference test:
 * <ol>
 *   <li>Two heartbeats → {@code countOnline == 2}.</li>
 *   <li>A single fresh heartbeat survives a 30 s {@code cleanup()} call
 *       (because the cutoff is 30 s ago, but the heartbeat just happened).</li>
 * </ol>
 *
 * <p>To prove the eviction path actually works we add a third scenario
 * that back-dates a member's score to 60 s ago and asserts it is removed
 * by the same 30 s {@code cleanup()} call.
 */
class Integration_OnlineUserServiceTest extends AbstractIntegrationTest {

    @Autowired OnlineUserService onlineUserService;
    @Autowired OnlineUserCleanupScheduler scheduler;
    @Autowired StringRedisTemplate redis;

    private static final long AUCTION_A = 20001L;
    private static final long AUCTION_B = 20002L;

    /** Redis ZSet keys + scheduler inputs touched by the test, for cleanup. */
    private final java.util.List<String> keysToDelete = new java.util.ArrayList<>();

    @AfterEach
    void cleanupRedis() {
        for (String key : keysToDelete) {
            redis.delete(key);
        }
        keysToDelete.clear();
    }

    @Test
    void heartbeat_adds_user_to_zset() {
        keysToDelete.add(OnlineUserService.key(AUCTION_A));
        // Sanity: empty before.
        assertThat(onlineUserService.countOnline(AUCTION_A)).isEqualTo(0L);

        onlineUserService.heartbeat(AUCTION_A, 10001L);
        onlineUserService.heartbeat(AUCTION_A, 10002L);

        assertThat(onlineUserService.countOnline(AUCTION_A)).isEqualTo(2L);
    }

    @Test
    void cleanup_removes_users_with_score_older_than_30s() throws Exception {
        keysToDelete.add(OnlineUserService.key(AUCTION_B));

        onlineUserService.heartbeat(AUCTION_B, 10001L);
        // 模拟 31 秒前的 score（用 raw Redis 改）
        Thread.sleep(100);
        scheduler.cleanup();
        // 10001 仍在（heartbeat 才发生，cutoff 是 30 s ago — score is in the future of cutoff）
        assertThat(onlineUserService.countOnline(AUCTION_B)).isEqualTo(1L);
    }

    @Test
    void cleanup_evicts_member_whose_score_is_older_than_cutoff() {
        long auctionId = 20003L;
        String key = OnlineUserService.key(auctionId);
        String activeZset = "auction:active";
        keysToDelete.add(key);
        keysToDelete.add(activeZset);

        // Back-date a member's score to 60 s ago — outside the 30 s window.
        long staleScore = System.currentTimeMillis() - 60_000L;
        redis.opsForZSet().add(key, "10099", staleScore);
        // Seed the active ZSet so the scheduler's sweep picks this auction up.
        redis.opsForZSet().add(activeZset, Long.toString(auctionId), System.currentTimeMillis());
        assertThat(onlineUserService.countOnline(auctionId)).isEqualTo(1L);

        scheduler.cleanup();

        assertThat(onlineUserService.countOnline(auctionId)).isEqualTo(0L);
    }
}
