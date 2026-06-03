package com.auction.auctionbackend.testsupport;

import org.junit.jupiter.api.Test;

/**
 * Smoke test for the test base. If this passes, the Spring context loads against
 * the running docker-compose MySQL/Redis, Flyway migrations apply cleanly, and
 * {@link RedissonConfig} provides a usable {@code RedissonClient} bean.
 *
 * <p>Subsequent tests should extend {@link AbstractIntegrationTest} directly.</p>
 */
class SmokeTest extends AbstractIntegrationTest {

    @Test
    void contextLoads() {
        // No-op: success means the context started without errors.
    }
}
