package com.auction.auctionbackend.domain.order.statemachine;

import com.auction.auctionbackend.domain.order.Order;
import com.auction.auctionbackend.domain.order.OrderRepository;
import com.auction.auctionbackend.event.OrderPaidEvent;
import com.auction.auctionbackend.event.OrderTimeoutEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.statemachine.listener.StateMachineListenerAdapter;
import org.springframework.statemachine.state.State;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * Persists order status changes and publishes the corresponding domain events.
 * Wired into the state machine via
 * {@link OrderStateMachineConfig#configure
 * (org.springframework.statemachine.config.builders.StateMachineConfigurationConfigurer)}.
 *
 * <p>State changes whose {@code from} is {@code null} are the machine-startup
 * "null → PENDING" pseudo-transition and are ignored. Same-state callbacks
 * (the framework fires one on {@code start()}) are also ignored.</p>
 */
@Component
public class OrderStateChangeListener
        extends StateMachineListenerAdapter<Order.Status, Order.Event> {

    private static final Logger log = LoggerFactory.getLogger(OrderStateChangeListener.class);

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Override
    @Transactional
    public void stateChanged(State<Order.Status, Order.Event> from,
                             State<Order.Status, Order.Event> to) {
        if (to == null) return;
        Order.Status newStatus = to.getId();
        if (newStatus == null) return;
        Order.Status oldStatus = (from == null) ? null : from.getId();

        // The very first stateChanged (null → PENDING on start()) represents
        // the machine's initial state, not a user-driven transition.
        if (oldStatus == null) return;
        if (oldStatus == newStatus) return;

        // Resolve the order id from the thread-local. The service sets it
        // before sending the event and clears it after.
        Long orderId = currentOrderId();
        if (orderId == null) {
            log.warn("stateChanged {} -> {} with no orderId in context; skipping persistence",
                oldStatus, newStatus);
            return;
        }

        Order order = orderRepository.findById(orderId).orElse(null);
        if (order == null) {
            log.warn("stateChanged {} -> {} but order {} not found in DB",
                oldStatus, newStatus, orderId);
            return;
        }
        if (order.getStatus() == newStatus) {
            // Already persisted by a concurrent path.
            return;
        }

        order.setStatus(newStatus);
        if (newStatus == Order.Status.PAID) {
            // We don't know the exact paid amount from the state machine —
            // OrderService.pay() is expected to have already set paidAmount,
            // paidAt, transactionId before driving the transition. We only
            // stamp a fallback paidAt here in case the caller didn't.
            if (order.getPaidAt() == null) {
                order.setPaidAt(Instant.now());
            }
        }
        orderRepository.save(order);
        log.info("order {} transitioned {} -> {}", orderId, oldStatus, newStatus);

        switch (newStatus) {
            case PAID -> publisher.publishEvent(
                new OrderPaidEvent(orderId, order.getBuyerId(), order.getPaidAmount()));
            case TIMEOUT -> publisher.publishEvent(
                new OrderTimeoutEvent(orderId, order.getAuctionId()));
            default -> { /* no domain event for other transitions */ }
        }
    }

    /**
     * Thread-local stash for "the order this thread is currently driving a
     * transition for". The service sets it before {@code sendEvent} and clears
     * it after, so the listener (which has no reference to the StateMachine
     * instance at fire time) can resolve which row to update.
     *
     * <p>Storing the id in a thread-local is the simplest correct solution:
     * the state machine processes events synchronously on the caller thread,
     * so there's no cross-thread race on this variable. The actual state-change
     * listener invocation also runs on the caller thread.</p>
     */
    private static final ThreadLocal<Long> CURRENT_ORDER_ID = new ThreadLocal<>();

    /** Called by {@link OrderStateMachineService} before sending the event. */
    static void setCurrentOrderId(Long id) {
        if (id == null) {
            CURRENT_ORDER_ID.remove();
        } else {
            CURRENT_ORDER_ID.set(id);
        }
    }

    private static Long currentOrderId() {
        return CURRENT_ORDER_ID.get();
    }
}
