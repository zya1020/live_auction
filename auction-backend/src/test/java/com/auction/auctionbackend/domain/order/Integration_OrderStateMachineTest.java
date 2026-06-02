package com.auction.auctionbackend.domain.order;

import com.auction.auctionbackend.domain.auction.Auction;
import com.auction.auctionbackend.domain.auction.AuctionRepository;
import com.auction.auctionbackend.domain.order.statemachine.OrderStateMachineService;
import com.auction.auctionbackend.domain.user.User;
import com.auction.auctionbackend.domain.user.UserRepository;
import com.auction.auctionbackend.testsupport.AbstractIntegrationTest;
import com.auction.auctionbackend.testsupport.RelistEventRecorder;
import com.auction.auctionbackend.testsupport.TestDataFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for the order state machine (Task 1.5). Verifies that the
 * state machine correctly drives the persisted {@link Order.Status} on disk
 * after each event, and that the timeout path emits the cross-aggregate
 * {@link com.auction.auctionbackend.event.AuctionReListedEvent}.
 *
 * <p>Two happy-path scenarios from the plan:
 * <ol>
 *   <li>{@code pending_to_paid_on_pay} — PAY event transitions PENDING → PAID.
 *       The post-acceptance assertion allows either PAID (single-step path) or
 *       CLOSED (chained PAID → CLOSED) so the test stays robust against the
 *       future task that wires OrderService.pay() to chain CLOSE.</li>
 *   <li>{@code pending_to_timeout_fires_relist} — TIMEOUT event transitions
 *       PENDING → TIMEOUT and
 *       {@code com.auction.auctionbackend.domain.order.statemachine.OrderEventListener#onTimeout}
 *       publishes an {@code AuctionReListedEvent} for the underlying auction.</li>
 * </ol>
 */
class Integration_OrderStateMachineTest extends AbstractIntegrationTest {

    @Autowired
    OrderStateMachineService sm;

    @Autowired
    OrderRepository orderRepository;

    @Autowired
    AuctionRepository auctionRepository;

    @Autowired
    UserRepository userRepository;

    @Autowired
    RelistEventRecorder relistEventRecorder;

    @Test
    void pending_to_paid_on_pay() {
        // Seed a seller and an auction so the FK from order_tbl.auction_id → auction.id
        // is satisfied. The auction itself stays in PENDING — we don't drive it through
        // any state machine events in this test.
        User seller = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        Auction a = TestDataFactory.makeAuction(Auction.Status.PENDING);
        a.setSellerId(seller.getId());
        auctionRepository.save(a);

        Order order = TestDataFactory.makeOrder(Order.Status.PENDING);
        order.setAuctionId(a.getId());
        Order o = orderRepository.save(order);

        sm.sendEvent(o.getId(), Order.Event.PAY);

        Order reloaded = orderRepository.findById(o.getId()).orElseThrow();
        assertThat(reloaded.getStatus())
            .isIn(Order.Status.PAID, Order.Status.CLOSED);
    }

    @Test
    void pending_to_timeout_fires_relist() {
        relistEventRecorder.clear();

        User seller = userRepository.save(TestDataFactory.makeUser(User.Role.HOST));
        Auction a = TestDataFactory.makeAuction(Auction.Status.PENDING);
        a.setSellerId(seller.getId());
        auctionRepository.save(a);

        Order order = TestDataFactory.makeOrder(Order.Status.PENDING);
        order.setAuctionId(a.getId());
        Order o = orderRepository.save(order);

        sm.sendEvent(o.getId(), Order.Event.TIMEOUT);

        Order reloaded = orderRepository.findById(o.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(Order.Status.TIMEOUT);
        assertThat(relistEventRecorder.receivedAuctionIds())
            .as("OrderEventListener.onTimeout must publish AuctionReListedEvent")
            .contains(a.getId());
    }
}
