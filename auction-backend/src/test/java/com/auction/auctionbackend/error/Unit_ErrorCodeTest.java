package com.auction.auctionbackend.error;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the public error-code numbers. Any drift in {@link ErrorCode} breaks clients
 * that switch on these integers, so this is a load-bearing contract test.
 */
class Unit_ErrorCodeTest {

    @Test
    void error_codes_match_design() {
        assertThat(ErrorCode.BID_TOO_LOW.getCode()).isEqualTo(40001);
        assertThat(ErrorCode.BID_DEBOUNCED.getCode()).isEqualTo(40002);
        assertThat(ErrorCode.WALLET_INSUFFICIENT.getCode()).isEqualTo(40301);
        assertThat(ErrorCode.JWT_MISSING.getCode()).isEqualTo(41001);
        assertThat(ErrorCode.RATE_LIMIT.getCode()).isEqualTo(42901);
    }
}
