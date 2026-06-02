package com.auction.auctionbackend.domain.order.statemachine;

import com.auction.auctionbackend.event.AuctionReListedEvent;
import com.auction.auctionbackend.event.OrderClosedEvent;
import com.auction.auctionbackend.event.OrderPaidEvent;
import com.auction.auctionbackend.event.OrderTimeoutEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Side-effect handler for the domain events published by
 * {@link OrderStateChangeListener} when the order state machine advances.
 *
 * <p>Responsibilities split across the events:
 * <ul>
 *   <li>{@link OrderPaidEvent} — wallet deduction has already happened inside
 *       {@code OrderService.pay()}; this listener only publishes a downstream
 *       {@link OrderClosedEvent} so the CLOSE transition can be chained
 *       (PAID → CLOSED) by a higher-level orchestrator. A future task will
 *       broadcast the PAID notification to the STOMP topic.</li>
 *   <li>{@link OrderTimeoutEvent} — publish an {@link AuctionReListedEvent} so
 *       the underlying auction can be re-listed, mirroring the design §6.2
 *       contract.</li>
 *   <li>{@link OrderClosedEvent} — log only for now; a future task will
 *       broadcast the CLOSED notification.</li>
 * </ul>
 *
 * <p>This class is intentionally thin and idempotent: re-delivery of the same
 * domain event is fine because each handler is a single short call.</p>
 */
@Component
public class OrderEventListener {

    private static final Logger log = LoggerFactory.getLogger(OrderEventListener.class);

    private final ApplicationEventPublisher publisher;

    public OrderEventListener(ApplicationEventPublisher publisher) {
        this.publisher = publisher;
    }

    /**
     * Fired after an order transitions to PAID. The wallet deduction has
     * already happened in {@code OrderService.pay()} before the PAY event
     * was sent. We publish a downstream {@link OrderClosedEvent} so the
     * CLOSE transition can be chained.
     */
    @EventListener
    public void onPaid(OrderPaidEvent event) {
        log.info("order {} PAID by buyer {} amount {} — publishing OrderClosedEvent",
            event.orderId(), event.buyerId(), event.amount());
        publisher.publishEvent(new OrderClosedEvent(event.orderId()));
    }

    /**
     * Fired after an order times out (PENDING → TIMEOUT). Per design §6.2
     * the underlying auction is re-listed; we forward a
     * {@link AuctionReListedEvent} that the auction state machine will
     * consume (Task 1.4 already wires that side).
     */
    @EventListener
    public void onTimeout(OrderTimeoutEvent event) {
        log.info("order {} TIMEOUT — publishing AuctionReListedEvent for auction {}",
            event.orderId(), event.auctionId());
        publisher.publishEvent(new AuctionReListedEvent(event.auctionId()));
    }

    /**
     * Fired after an order is closed (PAID → CLOSED). Future task: broadcast
     * the CLOSED notification over STOMP.
     */
    @EventListener
    public void onClosed(OrderClosedEvent event) {
        log.info("order {} CLOSED — STOMP broadcast is wired in a later task",
            event.orderId());
    }
}
