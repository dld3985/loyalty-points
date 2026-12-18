package com.loyaltypoints.domain;

/**
 * A data-driven expiry offering, read from the {@code expiry_policy} table.
 * {@code version} increments when the definition of a code changes.
 */
public record ExpiryPolicy(String code, int version, PeriodUnit unit, int amount, Boundary boundary) {

    public enum PeriodUnit {
        MONTHS,
        DAYS
    }

    /** INSTANT: expires at the same time of day. END_OF_DAY: usable through the end of that calendar day. */
    public enum Boundary {
        INSTANT,
        END_OF_DAY
    }

    public ExpiryPolicy {
        if (code == null || code.isBlank() || unit == null || boundary == null || amount <= 0 || version <= 0) {
            throw new IllegalArgumentException("Invalid expiry policy definition: " + code);
        }
    }
}
