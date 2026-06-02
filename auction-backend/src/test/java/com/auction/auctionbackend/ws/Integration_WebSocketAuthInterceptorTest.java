package com.auction.auctionbackend.ws;

import com.auction.auctionbackend.testsupport.AbstractIntegrationTest;
import com.auction.auctionbackend.util.JwtUtil;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.socket.WebSocketHandler;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Integration coverage for {@link WebSocketAuthInterceptor}. Runs under the
 * {@code test} profile so the synthetic {@code test-token-{userId}} bypass is
 * available (required for the cross-node E2E test in Task 6.4).
 */
class Integration_WebSocketAuthInterceptorTest extends AbstractIntegrationTest {

    @Autowired JwtUtil jwt;
    @Autowired WebSocketAuthInterceptor interceptor;

    private final WebSocketHandler handler = mock(WebSocketHandler.class);

    @Test
    void valid_jwt_in_authorization_header_injects_userId_and_role() {
        String token = jwt.generate(10001L, "BIDDER");
        MockHttpServletRequest http = new MockHttpServletRequest("GET", "/ws/auction");
        http.addHeader("Authorization", "Bearer " + token);
        ServerHttpRequest req = new ServletServerHttpRequest(http);
        ServerHttpResponse resp = new ServletServerHttpResponse(new MockHttpServletResponse());

        Map<String, Object> attrs = new HashMap<>();
        boolean accepted = interceptor.beforeHandshake(req, resp, handler, attrs);

        assertThat(accepted).isTrue();
        assertThat(attrs.get("userId")).isEqualTo(10001L);
        assertThat(attrs.get("role")).isEqualTo("BIDDER");
    }

    @Test
    void valid_jwt_in_query_string_injects_userId_and_role() {
        String token = jwt.generate(20002L, "ADMIN");
        MockHttpServletRequest http = new MockHttpServletRequest("GET", "/ws/auction");
        http.setQueryString("token=" + token);
        ServerHttpRequest req = new ServletServerHttpRequest(http);
        ServerHttpResponse resp = new ServletServerHttpResponse(new MockHttpServletResponse());

        Map<String, Object> attrs = new HashMap<>();
        boolean accepted = interceptor.beforeHandshake(req, resp, handler, attrs);

        assertThat(accepted).isTrue();
        assertThat(attrs.get("userId")).isEqualTo(20002L);
        assertThat(attrs.get("role")).isEqualTo("ADMIN");
    }

    @Test
    void missing_token_rejects_handshake_with_401() {
        MockHttpServletRequest http = new MockHttpServletRequest("GET", "/ws/auction");
        ServerHttpRequest req = new ServletServerHttpRequest(http);
        MockHttpServletResponse rawResp = new MockHttpServletResponse();
        ServerHttpResponse resp = new ServletServerHttpResponse(rawResp);

        Map<String, Object> attrs = new HashMap<>();
        boolean accepted = interceptor.beforeHandshake(req, resp, handler, attrs);

        assertThat(accepted).isFalse();
        assertThat(rawResp.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
        assertThat(attrs).isEmpty();
    }

    @Test
    void invalid_jwt_rejects_handshake_with_401() {
        MockHttpServletRequest http = new MockHttpServletRequest("GET", "/ws/auction");
        http.addHeader("Authorization", "Bearer not-a-real-jwt");
        ServerHttpRequest req = new ServletServerHttpRequest(http);
        MockHttpServletResponse rawResp = new MockHttpServletResponse();
        ServerHttpResponse resp = new ServletServerHttpResponse(rawResp);

        Map<String, Object> attrs = new HashMap<>();
        boolean accepted = interceptor.beforeHandshake(req, resp, handler, attrs);

        assertThat(accepted).isFalse();
        assertThat(rawResp.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
        assertThat(attrs).isEmpty();
    }

    @Test
    void test_profile_accepts_synthetic_token() {
        // test profile bypass: ?token=test-token-{userId} requires no JWT signing key
        MockHttpServletRequest http = new MockHttpServletRequest("GET", "/ws/auction");
        http.setQueryString("token=test-token-30003");
        ServerHttpRequest req = new ServletServerHttpRequest(http);
        ServerHttpResponse resp = new ServletServerHttpResponse(new MockHttpServletResponse());

        Map<String, Object> attrs = new HashMap<>();
        boolean accepted = interceptor.beforeHandshake(req, resp, handler, attrs);

        assertThat(accepted).isTrue();
        assertThat(attrs.get("userId")).isEqualTo(30003L);
        assertThat(attrs.get("role")).isEqualTo("BIDDER");
    }

    @Test
    void test_profile_synthetic_token_with_non_numeric_id_rejected() {
        MockHttpServletRequest http = new MockHttpServletRequest("GET", "/ws/auction");
        http.setQueryString("token=test-token-not-a-number");
        ServerHttpRequest req = new ServletServerHttpRequest(http);
        MockHttpServletResponse rawResp = new MockHttpServletResponse();
        ServerHttpResponse resp = new ServletServerHttpResponse(rawResp);

        Map<String, Object> attrs = new HashMap<>();
        boolean accepted = interceptor.beforeHandshake(req, resp, handler, attrs);

        assertThat(accepted).isFalse();
        assertThat(rawResp.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
        assertThat(attrs).isEmpty();
    }
}
