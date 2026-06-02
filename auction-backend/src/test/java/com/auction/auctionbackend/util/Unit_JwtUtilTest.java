package com.auction.auctionbackend.util;

import io.jsonwebtoken.JwtException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class Unit_JwtUtilTest {
    private final JwtUtil jwt = new JwtUtil("test-secret-key-must-be-long-enough-32bytes", 86400);

    @Test
    void round_trip() {
        String token = jwt.generate(10001L, "BIDDER");
        JwtUtil.Claims claims = jwt.parse(token);
        assertThat(claims.userId()).isEqualTo(10001L);
        assertThat(claims.role()).isEqualTo("BIDDER");
    }

    @Test
    void invalid_token_throws() {
        assertThatThrownBy(() -> jwt.parse("not-a-jwt"))
            .isInstanceOf(JwtException.class);
    }
}
