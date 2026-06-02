package com.auction.auctionbackend.domain.order.statemachine;

import com.auction.auctionbackend.domain.order.Order;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.statemachine.config.StateMachineConfigurerAdapter;
import org.springframework.statemachine.config.builders.StateMachineConfigurationConfigurer;
import org.springframework.statemachine.config.builders.StateMachineStateConfigurer;
import org.springframework.statemachine.config.builders.StateMachineTransitionConfigurer;

import java.util.EnumSet;

/**
 * Spring StateMachine configuration for the {@link Order} aggregate.
 *
 * <p>Per design §6.2, the order has 4 active states
 * ({@link Order.Status#PENDING}, {@link Order.Status#PAID},
 * {@link Order.Status#CLOSED}, {@link Order.Status#TIMEOUT}) and 3 events
 * ({@link Order.Event#PAY}, {@link Order.Event#CLOSE},
 * {@link Order.Event#TIMEOUT}). The {@link Order.Status#REFUNDED} state is
 * <em>not</em> reachable through the state machine (refunds are handled
 * outside the lifecycle) but is still listed in
 * {@link Order.Status} for completeness and to keep the enum
 * authoritative for callers.</p>
 *
 * <p>Transitions:
 * <ul>
 *   <li>PENDING → PAID on PAY</li>
 *   <li>PAID → CLOSED on CLOSE (chained after PAY; the {@code OrderEventListener}
 *       publishes a {@code OrderClosedEvent} on paid which the service feeds
 *       back as the next event in the same call)</li>
 *   <li>PENDING → TIMEOUT on TIMEOUT</li>
 * </ul>
 * </p>
 *
 * <p>Note: this class is <em>not</em> annotated with
 * {@code @EnableStateMachineFactory}. Spring StateMachine 4.x registers the
 * factory bean under the hard-coded name {@code "stateMachineFactory"}, and
 * a second {@code @EnableStateMachineFactory} would either fail to register
 * or replace the auction factory. Instead we provide our own
 * {@link OrderStateMachineFactoryBean} (see {@link #orderStateMachineFactory()})
 * which Spring registers under the distinct name
 * {@code "orderStateMachineFactory"}.</p>
 */
@Configuration
public class OrderStateMachineConfig
        extends StateMachineConfigurerAdapter<Order.Status, Order.Event> {

    @Bean(name = "orderStateMachineFactory")
    public OrderStateMachineFactoryBean orderStateMachineFactory() {
        return new OrderStateMachineFactoryBean();
    }

    @Autowired
    private OrderStateChangeListener stateChangeListener;

    @Override
    public void configure(StateMachineConfigurationConfigurer<Order.Status, Order.Event> config)
            throws Exception {
        config.withConfiguration()
            .listener(stateChangeListener);
    }

    @Override
    public void configure(StateMachineStateConfigurer<Order.Status, Order.Event> states)
            throws Exception {
        states.withStates()
            .initial(Order.Status.PENDING)
            // REFUNDED is intentionally excluded — it is a terminal state owned
            // by the refund flow, not by the lifecycle state machine.
            .states(EnumSet.of(
                Order.Status.PENDING,
                Order.Status.PAID,
                Order.Status.CLOSED,
                Order.Status.TIMEOUT))
            .end(Order.Status.CLOSED)
            .end(Order.Status.TIMEOUT);
    }

    @Override
    public void configure(StateMachineTransitionConfigurer<Order.Status, Order.Event> transitions)
            throws Exception {
        transitions
            .withExternal()
                .source(Order.Status.PENDING).target(Order.Status.PAID)
                .event(Order.Event.PAY)
            .and().withExternal()
                .source(Order.Status.PAID).target(Order.Status.CLOSED)
                .event(Order.Event.CLOSE)
            .and().withExternal()
                .source(Order.Status.PENDING).target(Order.Status.TIMEOUT)
                .event(Order.Event.TIMEOUT);
    }
}
