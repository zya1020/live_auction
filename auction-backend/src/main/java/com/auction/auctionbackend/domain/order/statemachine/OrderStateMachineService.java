package com.auction.auctionbackend.domain.order.statemachine;

import com.auction.auctionbackend.domain.order.Order;
import com.auction.auctionbackend.domain.order.OrderRepository;
import com.auction.auctionbackend.error.BusinessException;
import com.auction.auctionbackend.error.ErrorCode;
import jakarta.annotation.Resource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.statemachine.StateMachine;
import org.springframework.statemachine.config.StateMachineFactory;
import org.springframework.statemachine.support.DefaultStateMachineContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Per-order service that bridges the persistent {@link Order} entity and the
 * in-memory state machine. The state machine config (states + transitions)
 * lives in {@link OrderStateMachineConfig}; the side effects of state changes
 * (persistence + domain event publication) live in
 * {@link OrderStateChangeListener}.
 *
 * <p>For each {@link #sendEvent(Long, Order.Event)} call this service:</p>
 * <ol>
 *   <li>Loads the current order from the DB.</li>
 *   <li>Acquires (or restores) a state machine instance via the factory,
 *       addressed by {@code "order-" + orderId}.</li>
 *   <li>Re-seeds the machine state to match the persisted order status.</li>
 *   <li>Starts the machine and sends the event.</li>
 * </ol>
 *
 * <p>By the time {@code sendEvent} returns, the listener has already persisted
 * the new status to the DB and published the appropriate domain event — the
 * state machine processes events synchronously on the caller thread (default
 * {@code SyncTaskExecutor}).</p>
 *
 * <p>Note: the factory is injected by bean name
 * ({@code "orderStateMachineFactory"}). Spring StateMachine 4.x's
 * {@code @EnableStateMachineFactory} registers its factory bean under the
 * hard-coded name {@code "stateMachineFactory"}, so the auction factory
 * (registered by {@code @EnableStateMachineFactory} in
 * {@code AuctionStateMachineConfig}) and the order factory
 * (registered manually as {@link OrderStateMachineFactoryBean} under
 * {@code "orderStateMachineFactory"}) coexist in the context without a
 * bean-name collision.</p>
 */
@Service
public class OrderStateMachineService {

    @Resource(name = "orderStateMachineFactory")
    private StateMachineFactory<Order.Status, Order.Event> factory;

    @Autowired
    private OrderRepository orderRepository;

    /**
     * Drives the state machine for a single order.
     *
     * @param orderId the order whose state machine should be advanced
     * @param event   the event to send
     */
    @Transactional
    public void sendEvent(Long orderId, Order.Event event) {
        Order order = orderRepository.findById(orderId)
            .orElseThrow(() -> new BusinessException(ErrorCode.ORDER_NOT_FOUND));

        // 1. Acquire (or restore) a state machine instance for this order.
        String machineId = "order-" + orderId;
        StateMachine<Order.Status, Order.Event> sm = factory.getStateMachine(machineId);
        sm.stop();

        // 2. Restore the state machine to match the persisted order status.
        //    The config starts every new machine at PENDING; we need to fast-
        //    forward to the actual row status before sending the event. Using
        //    DefaultStateMachineContext is the supported 4.x way to rewind a
        //    state machine to an arbitrary state.
        Order.Status currentStatus = order.getStatus();
        DefaultStateMachineContext<Order.Status, Order.Event> ctx =
            new DefaultStateMachineContext<>(currentStatus, null, null, null);
        sm.getStateMachineAccessor().doWithAllRegions(access -> access.resetStateMachine(ctx));

        // 3. Stash the orderId in a thread-local so the listener can resolve
        //    which row to update. Spring StateMachine's default executor is
        //    synchronous, so the listener fires on this same thread before
        //    sendEvent() returns.
        OrderStateChangeListener.setCurrentOrderId(orderId);
        try {
            sm.start();
            sm.sendEvent(MessageBuilder.withPayload(event).build());
        } finally {
            OrderStateChangeListener.setCurrentOrderId(null);
        }
    }
}
