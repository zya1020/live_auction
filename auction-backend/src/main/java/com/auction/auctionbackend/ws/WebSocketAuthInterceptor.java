package com.auction.auctionbackend.ws;

import com.auction.auctionbackend.util.JwtUtil;
import io.jsonwebtoken.JwtException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Validates the JWT presented on a STOMP CONNECT handshake and injects
 * {@code userId}/{@code role} into the WebSocket session attributes.
 *
 * <p>Token discovery order:
 * <ol>
 *   <li>{@code Authorization: Bearer <jwt>} header — preferred for native clients.</li>
 *   <li>{@code ?token=<jwt>} query parameter — fallback for browser WebSocket
 *       clients that cannot set custom headers.</li>
 * </ol>
 *
 * <p>Under the {@code test} profile the interceptor additionally accepts a token
 * of the form {@code test-token-{userId}} (with role {@code BIDDER}). This bypass
 * is required for the cross-node E2E tests added in Task 6.4 and intentionally
 * does <em>not</em> activate in any other profile.
 *
 * <p>On missing/invalid token the handshake is rejected with HTTP 401.
 * Downstream message handling reads the injected attributes via the
 * {@link UserIdChannelInterceptor}.
 */
@Component
public class WebSocketAuthInterceptor implements HandshakeInterceptor {

    static final String ATTR_USER_ID = "userId";
    static final String ATTR_ROLE = "role";
    private static final String TEST_TOKEN_PREFIX = "test-token-";

    private final JwtUtil jwt;
    private final Environment environment;

    @Autowired
    public WebSocketAuthInterceptor(JwtUtil jwt, Environment environment) {
        this.jwt = jwt;
        this.environment = environment;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request,
                                   ServerHttpResponse response,
                                   WebSocketHandler wsHandler,
                                   Map<String, Object> attributes) {
        String token = extractToken(request);
        if (token == null || token.isBlank()) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }

        // Test profile bypass: accept synthetic tokens of the form `test-token-{userId}`
        // so the cross-node E2E test in Task 6.4 can connect without minting real JWTs.
        if (isTestProfileActive() && token.startsWith(TEST_TOKEN_PREFIX)) {
            String userIdPart = token.substring(TEST_TOKEN_PREFIX.length());
            try {
                Long userId = Long.valueOf(userIdPart);
                attributes.put(ATTR_USER_ID, userId);
                attributes.put(ATTR_ROLE, "BIDDER");
                return true;
            } catch (NumberFormatException e) {
                response.setStatusCode(HttpStatus.UNAUTHORIZED);
                return false;
            }
        }

        try {
            JwtUtil.Claims claims = jwt.parse(token);
            attributes.put(ATTR_USER_ID, claims.userId());
            attributes.put(ATTR_ROLE, claims.role());
            return true;
        } catch (JwtException | IllegalArgumentException e) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
    }

    @Override
    public void afterHandshake(ServerHttpRequest request,
                               ServerHttpResponse response,
                               WebSocketHandler wsHandler,
                               Exception exception) {
        // no-op
    }

    /**
     * Pulls the token from the {@code Authorization} header first, then falls back
     * to the {@code token} query parameter. Returns {@code null} when no token is
     * present in either location.
     */
    private String extractToken(ServerHttpRequest request) {
        List<String> auths = request.getHeaders().get("Authorization");
        if (auths != null && !auths.isEmpty()) {
            String value = auths.get(0);
            if (value != null && value.startsWith("Bearer ")) {
                return value.substring("Bearer ".length()).trim();
            }
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        URI uri = request.getURI();
        String query = uri.getRawQuery();
        if (query != null && !query.isEmpty()) {
            for (String pair : query.split("&")) {
                int eq = pair.indexOf('=');
                if (eq <= 0) continue;
                String key = pair.substring(0, eq);
                if ("token".equals(key)) {
                    String raw = pair.substring(eq + 1);
                    return URLDecoder.decode(raw, StandardCharsets.UTF_8);
                }
            }
        }
        return null;
    }

    private boolean isTestProfileActive() {
        String[] active = environment.getActiveProfiles();
        return Arrays.asList(active).contains("test");
    }
}
