package com.auction.auctionbackend.domain.auction.statemachine;

import com.auction.auctionbackend.domain.auction.Auction;
import com.auction.auctionbackend.domain.auction.AuctionRepository;
import com.auction.auctionbackend.event.AuctionCancelledEvent;
import com.auction.auctionbackend.event.AuctionEndedEvent;
import com.auction.auctionbackend.event.AuctionReListedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.statemachine.listener.StateMachineListenerAdapter;
import org.springframework.statemachine.state.State;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * Persists auction status changes and publishes the corresponding domain
 * events. Wired into the state machine via
 * {@link AuctionStateMachineConfig#configure
 * (org.springframework.statemachine.config.builders.StateMachineConfigurationConfigurer)}.
 *
 * <p>State changes whose {@code from} is {@code null} are the
 * machine-startup "null → PENDING" pseudo-transition and are ignored. Same-state
 * callbacks (the framework fires one on {@code start()}) are also ignored.</p>
 */
@Component
public class AuctionStateChangeListener
        extends StateMachineListenerAdapter<Auction.Status, Auction.Event> {

    private static final Logger log = LoggerFactory.getLogger(AuctionStateChangeListener.class);

    @Autowired
    private AuctionRepository auctionRepository;

    @Autowired
    private ApplicationEventPublisher publisher;

    /**
     * Used to maintain the {@code auction:active} Z-set consumed by
     * {@code TimerBroadcastScheduler} (plan Task 2.5). The plan originally
     * asked {@code AuctionService#start()} to add to the Z-set, but
     * status transitions are driven exclusively through the state machine
     * in this project (Task 1.3), so we hook membership maintenance here
     * instead. {@code null} operations on the template are tolerated
     * (e.g. if Redis is not on the classpath in some slim test slice).
     */
    @Autowired(required = false)
    private StringRedisTemplate redis;

    @Override
    @Transactional
    public void stateChanged(State<Auction.Status, Auction.Event> from,
                             State<Auction.Status, Auction.Event> to) {
        if (to == null) return;
        Auction.Status newStatus = to.getId();
        if (newStatus == null) return;
        Auction.Status oldStatus = (from == null) ? null : from.getId();

        // The very first stateChanged (null → PENDING on start()) represents
        // the machine's initial state, not a user-driven transition.
        if (oldStatus == null) return;
        if (oldStatus == newStatus) return;

        // Resolve the auction id from the state machine's extended state.
        // The service puts it there before sending the event.
        Long auctionId = currentAuctionId();
        if (auctionId == null) {
            log.warn("stateChanged {} -> {} with no auctionId in context; skipping persistence",
                oldStatus, newStatus);
            return;
        }

        Auction auction = auctionRepository.findById(auctionId).orElse(null);
        if (auction == null) {
            log.warn("stateChanged {} -> {} but auction {} not found in DB",
                oldStatus, newStatus, auctionId);
            return;
        }
        if (auction.getStatus() == newStatus) {
            // Already persisted by a concurrent path.
            return;
        }

        auction.setStatus(newStatus);
        if (newStatus == Auction.Status.ENDED
                || newStatus == Auction.Status.UNSOLD
                || newStatus == Auction.Status.CANCELLED) {
            auction.setActualEndTime(Instant.now());
        }
        auctionRepository.save(auction);
        log.info("auction {} transitioned {} -> {}", auctionId, oldStatus, newStatus);

        // Z-set lifecycle for the TIMER broadcast scheduler (Task 2.5).
        // Score is the wall-clock instant of the transition so the
        // scheduler can sort/observe if it ever needs to.
        if (redis != null) {
            try {
                if (newStatus == Auction.Status.ACTIVE) {
                    redis.opsForZSet().add(
                        "auction:active", auctionId.toString(),
                        System.currentTimeMillis());
                } else if (oldStatus == Auction.Status.ACTIVE) {
                    redis.opsForZSet().remove("auction:active", auctionId.toString());
                }
            } catch (RuntimeException zsetErr) {
                // Z-set is a hot-path index for TIMER broadcasts. A failure
                // here only means the next sweep may not pick the auction
                // up (or may pick it up one extra time) — never block the
                // state transition on it.
                log.warn("Failed to update auction:active Z-set for {}: {}",
                    auctionId, zsetErr.getMessage());
            }
        }

        switch (newStatus) {
            case ENDED -> publisher.publishEvent(new AuctionEndedEvent(auctionId));
            case CANCELLED -> publisher.publishEvent(new AuctionCancelledEvent(auctionId));
            case PENDING -> {
                // Re-list is ENDED → PENDING. PENDING is also the initial state
                // but that case is filtered above (oldStatus == null).
                if (oldStatus == Auction.Status.ENDED) {
                    publisher.publishEvent(new AuctionReListedEvent(auctionId));
                }
            }
            default -> { /* no domain event for other transitions */ }
        }
    }

    /**
     * Thread-local stash for "the auction this thread is currently driving a
     * transition for". The service sets it before {@code sendEvent} and clears
     * it after, so the listener (which has no reference to the StateMachine
     * instance at fire time) can resolve which row to update.
     *
     * <p>Storing the id in a thread-local is the simplest correct solution: the
     * state machine processes events synchronously on the caller thread, so
     * there's no cross-thread race on this variable. The actual state-change
     * listener invocation also runs on the caller thread.</p>
     */
    private static final ThreadLocal<Long> CURRENT_AUCTION_ID = new ThreadLocal<>();

    /** Called by {@link AuctionStateMachineService} before sending the event. */
    static void setCurrentAuctionId(Long id) {
        if (id == null) {
            CURRENT_AUCTION_ID.remove();
        } else {
            CURRENT_AUCTION_ID.set(id);
        }
    }

    private static Long currentAuctionId() {
        return CURRENT_AUCTION_ID.get();
    }
}
