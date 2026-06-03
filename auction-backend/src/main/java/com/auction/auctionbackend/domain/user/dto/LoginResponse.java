package com.auction.auctionbackend.domain.user.dto;

/**
 * Returned by both /api/user/register and /api/user/login. The token is a
 * HS256 JWT that the client must send as {@code Authorization: Bearer <token>}
 * on subsequent REST calls and as a STOMP CONNECT header on WebSocket upgrades.
 */
public class LoginResponse {
    private Long userId;
    private String token;

    public LoginResponse() {}
    public LoginResponse(Long userId, String token) {
        this.userId = userId;
        this.token = token;
    }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getToken() { return token; }
    public void setToken(String token) { this.token = token; }
}
