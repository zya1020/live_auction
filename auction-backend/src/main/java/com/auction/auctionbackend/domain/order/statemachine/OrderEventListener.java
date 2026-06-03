package com.auction.auctionbackend.domain.order.statemachine;

import com.auction.auctionbackend.domain.order.Order;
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
 * <p>Responsibilities:
 * <ul>
 *   <li>{@link OrderPaidEvent} — wallet deduction has already happened in
 *       {@code OrderService.pay()}; this listener publishes a downstream
 *       {@link OrderClosedEvent} so the PAID → CLOSED transition can be
 *       chained.</li>
 *   <li>{@link OrderClosedEvent} — drives the order state machine
 *       PAID → CLOSED (sends the CLOSE event).</li>
 *   <li>{@link OrderTimeoutEvent} — publishes an {@link AuctionReListedEvent}
 *       so the underlying auction can be re-listed (design §6.2).</li>
 * </ul>
 */
@Component
public class OrderEventListener {

    private static final Logger log = LoggerFactory.getLogger(OrderEventListener.class);

    private final ApplicationEventPublisher publisher;
    private final OrderStateMachineService orderStateMachineService;

    public OrderEventListener(ApplicationEventPublisher publisher,
                              OrderStateMachineService orderStateMachineService) {
        this.publisher = publisher;
        this.orderStateMachineService = orderStateMachineService;
    }

    @EventListener
    public void onPaid(OrderPaidEvent event) {
        log.info("order {} PAID by buyer {} amount {} — publishing OrderClosedEvent",
            event.orderId(), event.buyerId(), event.amount());
        publisher.publishEvent(new OrderClosedEvent(event.orderId()));
    }

    @EventListener
    public void onClosed(OrderClosedEvent event) {
        log.info("order {} CLOSED event — driving state machine PAID → CLOSED",
            event.orderId());
        try {
            orderStateMachineService.sendEvent(event.orderId(), Order.Event.CLOSE);
        } catch (Exception e) {
            log.warn("Failed to drive order {} to CLOSED via state machine: {}",
                event.orderId(), e.getMessage());
        }
    }

    @EventListener
    public void onTimeout(OrderTimeoutEvent event) {
        log.info("order {} TIMEOUT — publishing AuctionReListedEvent for auction {}",
            event.orderId(), event.auctionId());
        publisher.publishEvent(new AuctionReListedEvent(event.auctionId()));
    }
}
