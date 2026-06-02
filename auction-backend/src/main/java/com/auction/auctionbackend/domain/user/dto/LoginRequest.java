package com.auction.auctionbackend.domain.user.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * Login payload. v1 uses phone-only authentication (no password) since this
 * is a demo / training-camp scope; production should layer in OTP or
 * short-lived password.
 */
public class LoginRequest {
    @NotBlank
    private String phone;

    public LoginRequest() {}
    public LoginRequest(String phone) { this.phone = phone; }
    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }
}
