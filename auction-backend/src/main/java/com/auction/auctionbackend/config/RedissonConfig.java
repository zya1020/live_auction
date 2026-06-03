package com.auction.auctionbackend.config;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;

/**
 * Production {@link RedissonClient} configuration (plan Task 2.3).
 *
 * <p>Resolution order:
 * <ol>
 *   <li>{@code redisson.address} (e.g. {@code redis://10.0.0.1:6379}) — used in
 *       containerised deployments where the host/port split is awkward (Sentinel,
 *       Cluster, ssl-proxy). The test profile also sets this to
 *       {@code redis://localhost:6379}.</li>
 *   <li>{@code spring.data.redis.host} / {@code spring.data.redis.port} —
 *       fallback that mirrors the Spring Data Redis auto-config so a fresh
 *       checkout can boot with no extra properties.</li>
 * </ol>
 *
 * <p>Test runs use a separate {@code @TestConfiguration} (see
 * {@code testsupport.RedissonConfig}) marked {@code @Primary} and registered via
 * {@code @Import}. {@link ConditionalOnMissingBean} makes this prod bean back
 * off so we don't get a {@code BeanDefinitionOverrideException} on Spring Boot
 * 3.x where bean-override is disabled by default.
 *
 * <p>The {@link #redisObjectTemplate(RedisConnectionFactory)} bean is a
 * {@link RedisTemplate} that uses {@link GenericJackson2JsonRedisSerializer} for
 * values, so {@code convertAndSend(channel, payloadObject)} (Task 2.3 Pub/Sub
 * broadcast) serialises the BidBroadcast envelope as JSON. The default
 * Spring-Boot-provided {@code RedisTemplate<String,String>} is preserved for
 * plain-string key/value access (status, debounce, ranking).
 */
@Configuration
public class RedissonConfig {

    @Bean(destroyMethod = "shutdown")
    @ConditionalOnMissingBean(name = "redissonClient")
    public RedissonClient redissonClient(
            @Value("${redisson.address:#{null}}") String address,
            @Value("${spring.data.redis.host:localhost}") String host,
            @Value("${spring.data.redis.port:6379}") int port) {
        Config config = new Config();
        String finalAddress = (address != null && !address.isBlank())
                ? address
                : "redis://" + host + ":" + port;
        config.useSingleServer()
                .setAddress(finalAddress)
                .setConnectionPoolSize(32)
                .setConnectionMinimumIdleSize(8);
        return Redisson.create(config);
    }

    @Bean(name = "redisObjectTemplate")
    @ConditionalOnMissingBean(name = "redisObjectTemplate")
    public RedisTemplate<String, Object> redisObjectTemplate(RedisConnectionFactory factory) {
        RedisTemplate<String, Object> tpl = new RedisTemplate<>();
        tpl.setConnectionFactory(factory);
        StringRedisSerializer keys = new StringRedisSerializer();
        GenericJackson2JsonRedisSerializer values = new GenericJackson2JsonRedisSerializer();
        tpl.setKeySerializer(keys);
        tpl.setHashKeySerializer(keys);
        tpl.setValueSerializer(values);
        tpl.setHashValueSerializer(values);
        tpl.afterPropertiesSet();
        return tpl;
    }
}
