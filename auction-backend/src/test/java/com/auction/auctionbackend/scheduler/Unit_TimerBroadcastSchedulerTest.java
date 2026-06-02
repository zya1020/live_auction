package com.auction.auctionbackend.scheduler;

import com.auction.auctionbackend.ws.dto.TimerMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.ZSetOperations;

import java.util.LinkedHashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Pure JUnit + Mockito unit coverage for
 * {@link TimerBroadcastScheduler} (plan Task 2.5, design §7.2,
 * decision 5). Boots no Spring context — collaborators are
 * {@link StringRedisTemplate} and {@link RedisTemplate} mocks
 * hand-injected into the scheduler — so the assertions pin down
 * the exact interaction contract.
 *
 * <p>The contract under test is:
 * <ol>
 *   <li>Reads {@code auction:active} Z-set range [0, -1].</li>
 *   <li>For each id, reads {@code auction:{id}:end_time}.</li>
 *   <li>Publishes a {@link TimerMessage} JSON envelope on
 *       {@code ws:auction:{id}:events} via {@code redisObjectTemplate}.</li>
 *   <li>Skips ids with no cached end time and never throws on
 *       malformed payloads.</li>
 *   <li>Returns immediately when there are no active auctions.</li>
 * </ol>
 */
class Unit_TimerBroadcastSchedulerTest {

    private StringRedisTemplate redis;
    private ZSetOperations<String, String> zsetOps;
    private ValueOperations<String, String> valueOps;
    @SuppressWarnings("unchecked")
    private final RedisTemplate<String, Object> redisObjectTemplate = mock(RedisTemplate.class);

    private TimerBroadcastScheduler scheduler;

    @BeforeEach
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        zsetOps = mock(ZSetOperations.class);
        valueOps = mock(ValueOperations.class);
        when(redis.opsForZSet()).thenReturn(zsetOps);
        when(redis.opsForValue()).thenReturn(valueOps);

        scheduler = new TimerBroadcastScheduler();
        inject(scheduler, "redis", redis);
        inject(scheduler, "redisObjectTemplate", redisObjectTemplate);
    }

    @SuppressWarnings("SameParameterValue")
    private static void inject(Object target, String fieldName, Object value) {
        try {
            java.lang.reflect.Field f = target.getClass().getDeclaredField(fieldName);
            f.setAccessible(true);
            f.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("test setup failed: inject " + fieldName, e);
        }
    }

    // ------------------------------------------------------------------
    // Happy path: one active auction, end_time present.
    // ------------------------------------------------------------------

    @Test
    void broadcasts_endTimeMs_for_every_active_auction() {
        // Arrange: Z-set holds a single id, end_time is a millis string.
        Set<String> active = new LinkedHashSet<>();
        active.add("20001");
        active.add("20002");
        when(zsetOps.range("auction:active", 0, -1)).thenReturn(active);
        when(valueOps.get("auction:20001:end_time")).thenReturn("1717181130000");
        when(valueOps.get("auction:20002:end_time")).thenReturn("1717181190000");

        // Act
        scheduler.broadcast();

        // Assert: a TIMER message was published on each auction channel.
        ArgumentCaptor<String> channelCap = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object> payloadCap = ArgumentCaptor.forClass(Object.class);
        verify(redisObjectTemplate, org.mockito.Mockito.times(2))
            .convertAndSend(channelCap.capture(), payloadCap.capture());

        var channels = channelCap.getAllValues();
        var payloads = payloadCap.getAllValues();
        assertThat(channels).containsExactly(
            "ws:auction:20001:events",
            "ws:auction:20002:events");

        // First payload must carry the parsed endTimeMs.
        TimerMessage first = (TimerMessage) payloads.get(0);
        assertThat(first.type()).isEqualTo("TIMER");
        assertThat(first.auctionId()).isEqualTo(20001L);
        assertThat(first.endTimeMs()).isEqualTo(1717181130000L);
        // serverNowMs is currentTimeMillis at publish time — sanity-check
        // it is in the same ballpark (not zero, not negative).
        assertThat(first.serverNowMs()).isPositive()
            .isLessThanOrEqualTo(System.currentTimeMillis());
    }

    // ------------------------------------------------------------------
    // Empty Z-set: nothing to do, no publishes.
    // ------------------------------------------------------------------

    @Test
    void no_active_auctions_means_no_publishes() {
        when(zsetOps.range("auction:active", 0, -1)).thenReturn(Set.of());

        scheduler.broadcast();

        verifyNoInteractions(redisObjectTemplate);
    }

    @Test
    void null_zset_range_means_no_publishes() {
        when(zsetOps.range("auction:active", 0, -1)).thenReturn(null);

        scheduler.broadcast();

        verifyNoInteractions(redisObjectTemplate);
    }

    // ------------------------------------------------------------------
    // Id present in the Z-set but the end_time key hasn't been written
    // yet (e.g. the state-change listener ran but BidService hasn't
    // seeded the cache). Scheduler must skip without throwing.
    // ------------------------------------------------------------------

    @Test
    void skips_auctions_whose_end_time_is_not_yet_cached() {
        Set<String> active = new LinkedHashSet<>();
        active.add("30003");
        when(zsetOps.range("auction:active", 0, -1)).thenReturn(active);
        when(valueOps.get("auction:30003:end_time")).thenReturn(null);

        scheduler.broadcast();

        verify(redisObjectTemplate, never())
            .convertAndSend(anyString(), any(Object.class));
    }

    // ------------------------------------------------------------------
    // Defence: malformed end_time should not break the loop.
    // ------------------------------------------------------------------

    @Test
    void malformed_end_time_value_is_skipped_not_thrown() {
        Set<String> active = new LinkedHashSet<>();
        active.add("40004");
        when(zsetOps.range("auction:active", 0, -1)).thenReturn(active);
        when(valueOps.get("auction:40004:end_time")).thenReturn("not-a-number");

        scheduler.broadcast();

        verify(redisObjectTemplate, never())
            .convertAndSend(anyString(), any(Object.class));
    }

    // ------------------------------------------------------------------
    // Mixed sweep: one publishable auction, one that must be skipped.
    // ------------------------------------------------------------------

    @Test
    void mixed_zset_publishes_only_publishable_auctions() {
        Set<String> active = new LinkedHashSet<>();
        active.add("50001");
        active.add("50002");
        when(zsetOps.range("auction:active", 0, -1)).thenReturn(active);
        when(valueOps.get("auction:50001:end_time")).thenReturn("1718000000000");
        when(valueOps.get("auction:50002:end_time")).thenReturn(null);

        scheduler.broadcast();

        verify(redisObjectTemplate, org.mockito.Mockito.times(1))
            .convertAndSend(eq("ws:auction:50001:events"), any(Object.class));
        verify(redisObjectTemplate, never())
            .convertAndSend(eq("ws:auction:50002:events"), any(Object.class));
    }

    // ------------------------------------------------------------------
    // Defence: a publish failure on one auction must not stop the loop
    // and must not propagate. Other auctions still go out.
    // ------------------------------------------------------------------

    @Test
    void publish_failure_on_one_auction_does_not_block_others() {
        Set<String> active = new LinkedHashSet<>();
        active.add("60001");
        active.add("60002");
        when(zsetOps.range("auction:active", 0, -1)).thenReturn(active);
        when(valueOps.get("auction:60001:end_time")).thenReturn("1718111000000");
        when(valueOps.get("auction:60002:end_time")).thenReturn("1718112000000");
        // First publish throws; second must still be attempted.
        org.mockito.Mockito.doThrow(new RuntimeException("redis down"))
            .when(redisObjectTemplate)
            .convertAndSend(eq("ws:auction:60001:events"), any(Object.class));

        scheduler.broadcast();

        verify(redisObjectTemplate).convertAndSend(
            eq("ws:auction:60001:events"), any(Object.class));
        verify(redisObjectTemplate).convertAndSend(
            eq("ws:auction:60002:events"), any(Object.class));
    }

    // ------------------------------------------------------------------
    // Sanity: the scheduler is annotated with fixedRate 30s. We don't
    // boot Spring here, but we can reflectively verify the annotation
    // is present so a refactor can't quietly drop the cadence.
    // ------------------------------------------------------------------

    @Test
    void broadcast_is_annotated_with_30s_fixed_rate() throws NoSuchMethodException {
        var m = TimerBroadcastScheduler.class.getMethod("broadcast");
        var scheduled = m.getAnnotation(
            org.springframework.scheduling.annotation.Scheduled.class);
        assertThat(scheduled).isNotNull();
        assertThat(scheduled.fixedRate()).isEqualTo(30_000L);
    }
}
