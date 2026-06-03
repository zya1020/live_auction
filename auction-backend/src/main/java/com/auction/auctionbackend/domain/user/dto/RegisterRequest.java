package com.auction.auctionbackend.domain.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * Registration payload. The phone must be a valid mainland China mobile number
 * (11 digits, prefix 1[3-9]); the nickname is required and is the value shown
 * to other participants in the live room.
 */
public class RegisterRequest {
    @NotBlank
    @Pattern(regexp = "^1[3-9]\\d{9}$", message = "手机号格式错")
    private String phone;

    @NotBlank
    private String nickname;

    public RegisterRequest() {}
    public RegisterRequest(String phone, String nickname) {
        this.phone = phone;
        this.nickname = nickname;
    }
    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }
    public String getNickname() { return nickname; }
    public void setNickname(String nickname) { this.nickname = nickname; }
}
