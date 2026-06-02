package com.auction.auctionbackend.domain.auction.statemachine;

import com.auction.auctionbackend.domain.auction.Auction;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.statemachine.StateContext;
import org.springframework.statemachine.config.EnableStateMachineFactory;
import org.springframework.statemachine.config.StateMachineConfigurerAdapter;
import org.springframework.statemachine.config.builders.StateMachineConfigurationConfigurer;
import org.springframework.statemachine.config.builders.StateMachineStateConfigurer;
import org.springframework.statemachine.config.builders.StateMachineTransitionConfigurer;

import java.util.EnumSet;

/**
 * Spring StateMachine configuration for the {@link Auction} aggregate.
 *
 * <p>Per design §6.1, the auction has 5 states
 * ({@link Auction.Status#PENDING}, {@link Auction.Status#ACTIVE},
 * {@link Auction.Status#ENDED}, {@link Auction.Status#UNSOLD},
 * {@link Auction.Status#CANCELLED}) and 7 events
 * ({@link Auction.Event#START}, {@link Auction.Event#BID},
 * {@link Auction.Event#EXTEND}, {@link Auction.Event#END},
 * {@link Auction.Event#HIT_MAX}, {@link Auction.Event#CANCEL},
 * {@link Auction.Event#RE_LIST}).</p>
 *
 * <p>There are TWO transitions for the {@link Auction.Event#END} event — one to
 * {@link Auction.Status#ENDED} and one to {@link Auction.Status#UNSOLD} — which
 * must carry <em>mutually exclusive</em> guard conditions. Spring StateMachine
 * refuses to start with two unconstrained transitions for the same event on the
 * same source, so we use a guard on each:
 * <ul>
 *   <li>ACTIVE → ENDED when {@code hasAnyBid(ctx) == true}</li>
 *   <li>ACTIVE → UNSOLD when {@code hasAnyBid(ctx) == false}</li>
 * </ul>
 * The caller (see {@link AuctionStateMachineService#sendEvent}) is responsible
 * for writing the boolean into the extended state variable {@code hasAnyBid}
 * <em>before</em> sending the event.</p>
 *
 * <p>This configuration uses {@link EnableStateMachineFactory} so each auction
 * gets its own state machine instance addressed by
 * {@code "auction-" + auctionId}.</p>
 */
@Configuration
@EnableStateMachineFactory
public class AuctionStateMachineConfig
        extends StateMachineConfigurerAdapter<Auction.Status, Auction.Event> {

    @Autowired
    private AuctionStateChangeListener stateChangeListener;

    @Override
    public void configure(StateMachineConfigurationConfigurer<Auction.Status, Auction.Event> config)
            throws Exception {
        config.withConfiguration()
            .listener(stateChangeListener);
    }

    @Override
    public void configure(StateMachineStateConfigurer<Auction.Status, Auction.Event> states)
            throws Exception {
        states.withStates()
            .initial(Auction.Status.PENDING)
            .states(EnumSet.allOf(Auction.Status.class))
            .end(Auction.Status.ENDED)
            .end(Auction.Status.UNSOLD)
            .end(Auction.Status.CANCELLED);
    }

    @Override
    public void configure(StateMachineTransitionConfigurer<Auction.Status, Auction.Event> transitions)
            throws Exception {
        transitions
            .withExternal()
                .source(Auction.Status.PENDING).target(Auction.Status.ACTIVE)
                .event(Auction.Event.START)
            .and().withExternal()
                .source(Auction.Status.ACTIVE).target(Auction.Status.ACTIVE)
                .event(Auction.Event.BID)
            .and().withExternal()
                .source(Auction.Status.ACTIVE).target(Auction.Status.ACTIVE)
                .event(Auction.Event.EXTEND)
            // ── END: two mutually exclusive transitions, guarded on hasAnyBid ──
            .and().withExternal()
                .source(Auction.Status.ACTIVE).target(Auction.Status.ENDED)
                .event(Auction.Event.END)
                .guard(ctx -> hasAnyBid(ctx))     // has at least one bid → ENDED
            .and().withExternal()
                .source(Auction.Status.ACTIVE).target(Auction.Status.UNSOLD)
                .event(Auction.Event.END)
                .guard(ctx -> !hasAnyBid(ctx))    // no bids at all → UNSOLD
            .and().withExternal()
                .source(Auction.Status.ACTIVE).target(Auction.Status.ENDED)
                .event(Auction.Event.HIT_MAX)
            .and().withExternal()
                .source(Auction.Status.ACTIVE).target(Auction.Status.CANCELLED)
                .event(Auction.Event.CANCEL)
            .and().withExternal()
                .source(Auction.Status.PENDING).target(Auction.Status.CANCELLED)
                .event(Auction.Event.CANCEL)
            .and().withExternal()
                .source(Auction.Status.ENDED).target(Auction.Status.PENDING)
                .event(Auction.Event.RE_LIST);
    }

    /**
     * Reads the {@code hasAnyBid} flag from the extended state. The service
     * populates this key before sending the {@link Auction.Event#END} event so
     * the guard can pick between ENDED and UNSOLD.
     */
    static boolean hasAnyBid(StateContext<Auction.Status, Auction.Event> ctx) {
        Object hasBid = ctx.getExtendedState()
            .getVariables().get("hasAnyBid");
        return Boolean.TRUE.equals(hasBid);
    }
}
