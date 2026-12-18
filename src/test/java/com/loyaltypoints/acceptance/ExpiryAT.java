package com.loyaltypoints.acceptance;

import static com.loyaltypoints.acceptance.AcceptanceTarget.unique;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import com.loyaltypoints.support.Http;
import com.loyaltypoints.support.Http.Response;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Points expire, and the ones closest to expiry are spent first. Criteria AC-14 and AC-15. */
@Tag("acceptance")
class ExpiryAT {

    private final Http api = AcceptanceTarget.http();

    @AfterEach
    void restoreClock() {
        if (!AcceptanceTarget.external()) {
            AcceptanceTarget.clock().reset();
        }
    }

    @Test
    @DisplayName(
            "AC-14 GIVEN points earned on 15 March WHEN 12 months pass THEN they are usable through the end of 15 March UTC and not from 16 March 00:00")
    void ac14_expiryAtEndOfDayAfterTwelveMonths() {
        assumeFalse(AcceptanceTarget.external(), "needs a controllable clock");
        String customer = unique("alice");
        AcceptanceTarget.clock().set(Instant.parse("2026-03-15T14:30:00Z"));
        Response earned = api.earn(customer, unique("order"), "100.00");
        assertThat(earned.json().path("expiresAt").asString()).isEqualTo("2027-03-16T00:00:00Z");
        assertThat(earned.json().path("expiryPolicy").path("code").asString()).isEqualTo("CALENDAR_12M_END_OF_DAY");

        AcceptanceTarget.clock().set(Instant.parse("2027-03-15T23:59:59.999999Z"));
        assertThat(api.availablePoints(customer)).isEqualTo(100);
        assertThat(api.redeem(customer, unique("key"), "free-coffee").status()).isEqualTo(201);

        AcceptanceTarget.clock().set(Instant.parse("2027-03-16T00:00:00Z"));
        assertThat(api.availablePoints(customer)).isZero();
        Response late = api.redeem(customer, unique("key"), "free-coffee");
        assertThat(late.status()).isEqualTo(409);
        assertThat(late.code()).isEqualTo("INSUFFICIENT_POINTS");
        assertThat(late.json().path("availablePoints").asLong()).isZero();

        AcceptanceTarget.clock().set(Instant.parse("2027-03-16T00:00:00.000001Z"));
        assertThat(api.availablePoints(customer)).isZero();
    }

    @Test
    @DisplayName(
            "AC-15 GIVEN points earned at different times WHEN a reward is redeemed THEN the points closest to expiry are consumed first")
    void ac15_earliestExpiryFirst() {
        assumeFalse(AcceptanceTarget.external(), "needs a controllable clock");
        String customer = unique("alice");
        AcceptanceTarget.clock().set(Instant.parse("2026-01-10T10:00:00Z"));
        api.earn(customer, unique("order"), "30.00"); // expires 2027-01-11
        AcceptanceTarget.clock().set(Instant.parse("2026-06-10T10:00:00Z"));
        api.earn(customer, unique("order"), "100.00"); // expires 2027-06-11

        AcceptanceTarget.clock().set(Instant.parse("2026-12-01T10:00:00Z"));
        Response redemption = api.redeem(customer, unique("key"), "free-coffee");

        JsonNode allocations = redemption.json().path("allocations");
        assertThat(allocations.size()).isEqualTo(2);
        assertThat(allocations.get(0).path("points").asLong()).isEqualTo(30);
        assertThat(allocations.get(0).path("expiresAt").asString()).isEqualTo("2027-01-11T00:00:00Z");
        assertThat(allocations.get(1).path("points").asLong()).isEqualTo(20);
        assertThat(allocations.get(1).path("expiresAt").asString()).isEqualTo("2027-06-11T00:00:00Z");
        // After the older grant would have expired, the remaining 80 points are all still usable.
        AcceptanceTarget.clock().set(Instant.parse("2027-02-01T10:00:00Z"));
        assertThat(api.availablePoints(customer)).isEqualTo(80);
        Response balance = api.balance(customer);
        assertThat(balance.json().path("nextExpiry").path("points").asLong()).isEqualTo(80);
        assertThat(balance.json().path("nextExpiry").path("expiresAt").asString())
                .isEqualTo("2027-06-11T00:00:00Z");
    }
}
