package com.auction.auctionbackend.domain.auction.statemachine;

import com.auction.auctionbackend.domain.auction.Auction;
import com.auction.auctionbackend.domain.auction.AuctionRepository;
import com.auction.auctionbackend.domain.bid.BidRepository;
import com.auction.auctionbackend.error.BusinessException;
import com.auction.auctionbackend.error.ErrorCode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.statemachine.StateMachine;
import org.springframework.statemachine.config.StateMachineFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Per-auction service that bridges the persistent {@link Auction} entity and
 * the in-memory state machine. The state machine config (states + transitions
 * + guards) lives in {@link AuctionStateMachineConfig}; the side effects of
 * state changes (persistence + domain event publication) live in
 * {@link AuctionStateChangeListener}.
 *
 * <p>For each {@link #sendEvent(Long, Auction.Event)} call this service:</p>
 * <ol>
 *   <li>Loads the current auction from the DB.</li>
 *   <li>Acquires (or restores) a state machine instance via the factory,
 *       addressed by {@code "auction-" + auctionId}.</li>
 *   <li>Re-seeds the extended state with the auction id and the
 *       {@code hasAnyBid} flag (the latter is required by the mutually
 *       exclusive END guards in the state machine config).</li>
 *   <li>Starts the machine and sends the event.</li>
 * </ol>
 *
 * <p>By the time {@code sendEvent} returns, the listener has already
 * persisted the new status to the DB and published the appropriate domain
 * event — the state machine processes events synchronously on the caller
 * thread (default {@code SyncTaskExecutor}).</p>
 */
@Service
public class AuctionStateMachineService {

    @Autowired
    private StateMachineFactory<Auction.Status, Auction.Event> factory;

    @Autowired
    private AuctionRepository auctionRepository;

    @Autowired
    private BidRepository bidRepository;

    /**
     * Drives the state machine for a single auction.
     *
     * @param auctionId the auction whose state machine should be advanced
     * @param event     the event to send
     */
    @Transactional
    public void sendEvent(Long auctionId, Auction.Event event) {
        Auction auction = auctionRepository.findById(auctionId)
            .orElseThrow(() -> new BusinessException(ErrorCode.AUCTION_NOT_FOUND));

        // 1. Acquire (or restore) a state machine instance for this auction.
        String machineId = "auction-" + auctionId;
        StateMachine<Auction.Status, Auction.Event> sm = factory.getStateMachine(machineId);
        sm.stop();

        // 2. Restore the state machine to match the persisted auction status.
        //    The config starts every new machine at PENDING; we need to fast-
        //    forward to the actual row status before sending the event. Using
        //    DefaultStateMachineContext is the supported 4.x way to rewind a
        //    state machine to an arbitrary state.
        Auction.Status currentStatus = auction.getStatus();
        org.springframework.statemachine.support.DefaultStateMachineContext<Auction.Status, Auction.Event> ctx =
            new org.springframework.statemachine.support.DefaultStateMachineContext<>(
                currentStatus, null, null, null);
        sm.getStateMachineAccessor().doWithAllRegions(access -> access.resetStateMachine(ctx));

        // 3. Hydrate the extended state. The auctionId is consumed by
        //    AuctionStateChangeListener; hasAnyBid is consumed by the END guards.
        sm.getExtendedState().getVariables().put("auctionId", auctionId);
        sm.getExtendedState().getVariables().put("hasAnyBid",
            bidRepository.existsByAuctionId(auctionId));

        // 4. Stash the auctionId in a thread-local so the listener can resolve
        //    which row to update. Spring StateMachine's default executor is
        //    synchronous, so the listener fires on this same thread before
        //    sendEvent() returns.
        AuctionStateChangeListener.setCurrentAuctionId(auctionId);
        try {
            sm.start();
            sm.sendEvent(MessageBuilder.withPayload(event).build());
        } finally {
            AuctionStateChangeListener.setCurrentAuctionId(null);
        }
    }
}
