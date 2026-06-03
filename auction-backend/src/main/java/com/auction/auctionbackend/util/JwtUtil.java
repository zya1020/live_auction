package com.auction.auctionbackend.util;

import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * JWT issuance + verification helper. Used by STOMP CONNECT (Task 2.1) and the
 * REST auth interceptor (Task 0.6a). The signing key is derived from the
 * {@code jwt.secret} property and is HS-only — the secret must be at least
 * 32 bytes (256 bits) to satisfy {@link Keys#hmacShaKeyFor(byte[])}.
 */
@Component
public class JwtUtil {
    private final SecretKey key;
    private final long ttlSeconds;

    public JwtUtil(@Value("${jwt.secret}") String secret,
                   @Value("${jwt.ttl-seconds:86400}") long ttl) {
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.ttlSeconds = ttl;
    }

    public String generate(Long userId, String role) {
        return Jwts.builder()
            .subject(String.valueOf(userId))
            .claim("role", role)
            .issuedAt(new Date())
            .expiration(new Date(System.currentTimeMillis() + ttlSeconds * 1000))
            .signWith(key)
            .compact();
    }

    public Claims parse(String token) {
        Jws<io.jsonwebtoken.Claims> jws = Jwts.parser()
            .verifyWith(key)
            .build()
            .parseSignedClaims(token);
        io.jsonwebtoken.Claims c = jws.getPayload();
        return new Claims(Long.valueOf(c.getSubject()), (String) c.get("role"));
    }

    public record Claims(Long userId, String role) {}
}
