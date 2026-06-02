package com.auction.auctionbackend.testsupport;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Test-only Redisson client. The production Redisson auto-configuration (when added in Task 1.x)
 * may not yet exist on the classpath, or its defaults may not be appropriate for tests, so this
 * config explicitly creates a {@link RedissonClient} from the {@code redisson.address} property.
 *
 * <p>Marked {@link Primary @Primary} so any test that autowires {@code RedissonClient} gets this
 * instance.</p>
 */
@TestConfiguration
public class RedissonConfig {

    @Bean(destroyMethod = "shutdown")
    @Primary
    public RedissonClient redissonClient(
        @Value("${redisson.address}") String address) {
        Config config = new Config();
        config.useSingleServer()
            .setAddress(address)
            .setConnectionPoolSize(32)
            .setConnectionMinimumIdleSize(8);
        return Redisson.create(config);
    }
}
