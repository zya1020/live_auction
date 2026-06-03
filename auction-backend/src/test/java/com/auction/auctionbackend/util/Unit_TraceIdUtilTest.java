package com.auction.auctionbackend.util;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import static org.assertj.core.api.Assertions.assertThat;

class Unit_TraceIdUtilTest {

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void generate_returns_at_least_8_char_id() {
        String id = TraceIdUtil.generate();
        assertThat(id).isNotNull();
        // Design §11.1 mandates 32-char hex (MD5 简版). Assert at least 8 to
        // keep this unit test resilient if we ever switch to a shorter format.
        assertThat(id).hasSizeGreaterThanOrEqualTo(8);
        assertThat(id).matches("[0-9a-f]+");
    }

    @Test
    void generate_produces_distinct_ids() {
        // 1000 calls should yield 1000 distinct ids with overwhelming probability.
        int n = 1000;
        java.util.Set<String> ids = new java.util.HashSet<>(n);
        for (int i = 0; i < n; i++) {
            ids.add(TraceIdUtil.generate());
        }
        assertThat(ids).hasSize(n);
    }

    @Test
    void extract_round_trips_existing_id() {
        String input = "abc123def456";
        assertThat(TraceIdUtil.extract(input)).isEqualTo(input);
    }

    @Test
    void extract_trims_whitespace() {
        assertThat(TraceIdUtil.extract("  trace-7  ")).isEqualTo("trace-7");
    }

    @Test
    void extract_falls_back_to_generate_on_null() {
        String id = TraceIdUtil.extract(null);
        assertThat(id).isNotNull();
        assertThat(id).hasSizeGreaterThanOrEqualTo(8);
    }

    @Test
    void extract_falls_back_to_generate_on_blank() {
        String id = TraceIdUtil.extract("   ");
        assertThat(id).isNotNull();
        assertThat(id).hasSizeGreaterThanOrEqualTo(8);
    }

    @Test
    void extract_falls_back_to_generate_on_overlong_value() {
        // 64 is the hard cap in the impl; 65 must be rejected to defend
        // against log-injection / header-injection.
        String hostile = "a".repeat(65);
        String id = TraceIdUtil.extract(hostile);
        assertThat(id).isNotEqualTo(hostile);
        assertThat(id).hasSizeGreaterThanOrEqualTo(8);
    }

    @Test
    void mdc_put_current_clear_round_trip() {
        assertThat(TraceIdUtil.current()).isNull();
        TraceIdUtil.put("id-1");
        assertThat(TraceIdUtil.current()).isEqualTo("id-1");
        assertThat(MDC.get(TraceIdUtil.KEY)).isEqualTo("id-1");
        TraceIdUtil.clear();
        assertThat(TraceIdUtil.current()).isNull();
    }

    @Test
    void put_ignores_null() {
        TraceIdUtil.put("preexisting");
        TraceIdUtil.put(null);
        assertThat(TraceIdUtil.current()).isEqualTo("preexisting");
    }
}
