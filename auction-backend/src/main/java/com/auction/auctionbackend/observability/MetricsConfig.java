package com.auction.auctionbackend.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Prometheus / Micrometer metric registry beans (plan Task 5.2, design §11.2).
 *
 * <p>Spring Boot's {@code spring-boot-starter-actuator} auto-configures a
 * {@link MeterRegistry} and exposes {@code /actuator/prometheus} (see
 * {@code application.yml}). This class only declares the domain-specific
 * {@link Counter} beans that the bidding and wallet services use to record
 * outcomes.
 *
 * <p>Names follow Micrometer's dot.separated convention; the Prometheus
 * registry will rewrite them to {@code auction_bid_accepted_total} etc.
 * (underscored, {@code _total} suffix for counters).
 *
 * <p>Tag-bearing counters (e.g. {@code auction.bid.rejected{reason=...}}) are
 * looked up through the injected {@code MeterRegistry} at the call site so
 * the cardinality is bounded by the {@code ErrorCode} enum and the registry
 * dedupes repeats.
 */
@Configuration
public class MetricsConfig {

    /** Successful bids (DB row persisted, broadcast published). */
    @Bean
    public Counter bidAccepted(MeterRegistry registry) {
        return Counter.builder("auction.bid.accepted")
            .description("Bids that passed all checks and were persisted")
            .register(registry);
    }

    /** Synchronous end-time extensions triggered inside the last 10s window. */
    @Bean
    public Counter auctionExtend(MeterRegistry registry) {
        return Counter.builder("auction.extend.count")
            .description("Auction end-time extensions triggered by a last-second bid")
            .register(registry);
    }

    /** Wallet CAS misses on freeze — proxy for design §11.2 wallet-fail rate. */
    @Bean
    public Counter walletFreezeFail(MeterRegistry registry) {
        return Counter.builder("auction.wallet.freeze.fail")
            .description("Wallet freeze attempts that exhausted the CAS retry budget")
            .register(registry);
    }
}
