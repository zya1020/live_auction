package com.auction.auctionbackend.testsupport;

import com.auction.auctionbackend.event.AuctionReListedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Test-only recorder for {@link AuctionReListedEvent}s.
 *
 * <p>Lives in the top-level testsupport package (not as a static nested class
 * inside the test) so that Spring's component scan picks it up as a managed
 * bean. The cross-aggregate timeout path
 * ({@code OrderEventListener.onTimeout → AuctionReListedEvent}) is verified
 * by asserting on the auctionIds this bean captured.</p>
 *
 * <p>Call {@link #clear()} at the start of each test that depends on a clean
 * slate — the recorder is a Spring singleton, so events from earlier tests
 * would otherwise leak across.</p>
 */
@Component
public class RelistEventRecorder {

    private final CopyOnWriteArrayList<AuctionReListedEvent> received = new CopyOnWriteArrayList<>();

    @EventListener
    public void onRelist(AuctionReListedEvent e) {
        received.add(e);
    }

    /** Drop any previously captured events. */
    public void clear() {
        received.clear();
    }

    /** Snapshot of the auction ids of every captured relist event. */
    public List<Long> receivedAuctionIds() {
        return received.stream().map(AuctionReListedEvent::auctionId).toList();
    }
}
