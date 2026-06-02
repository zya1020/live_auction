package com.auction.auctionbackend.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;

/**
 * HTTP security baseline. All REST endpoints are permitAll at the filter level
 * because REST auth runs in {@link com.auction.auctionbackend.security.RestAuthInterceptor}
 * (so we can return 401 with a JSON body via {@code GlobalExceptionHandler}).
 * WebSocket auth is enforced by STOMP {@code ChannelInterceptor} in Task 2.1.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {
    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .csrf(c -> c.disable())
            .authorizeHttpRequests(a -> a.anyRequest().permitAll())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        return http.build();
    }
}
