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

/** Tier status. Criteria AC-29 and AC-30, against the example program's tiers. */
@Tag("acceptance")
class TierAT {

    private final Http api = AcceptanceTarget.http();

    @AfterEach
    void restoreClock() {
        if (!AcceptanceTarget.external()) {
            AcceptanceTarget.clock().reset();
        }
    }

    @Test
    @DisplayName(
            "AC-29 GIVEN points earned in the last 12 months WHEN the tier is read THEN it follows the thresholds, counts points even after they are spent, and drops when a purchase is refunded")
    void ac29_tierFollowsNetPointsEarned() {
        String customer = unique("alice");
        String big = unique("order");
        api.earn(customer, unique("order"), "499.00");
        Response below = api.tier(customer);
        api.earn(customer, big, "1501.00");
        api.redeem(customer, unique("key"), "tote-bag");
        Response gold = api.tier(customer);

        api.refund(customer, big, unique("refund"), "1501.00");
        Response afterRefund = api.tier(customer);

        assertThat(below.status()).isEqualTo(200);
        assertThat(below.json().has("tier")).isFalse();
        assertThat(below.json().path("qualifyingPoints").asLong()).isEqualTo(499);
        assertThat(below.json().path("nextTier").path("tier").asString()).isEqualTo("Silver");
        assertThat(below.json().path("nextTier").path("pointsNeeded").asLong()).isEqualTo(1);
        assertThat(gold.json().path("tier").asString()).isEqualTo("Gold");
        assertThat(gold.json().path("qualifyingPoints").asLong()).isEqualTo(2000);
        assertThat(gold.json().path("nextTier").path("pointsNeeded").asLong()).isEqualTo(3000);
        assertThat(afterRefund.json().has("tier")).isFalse();
        assertThat(afterRefund.json().path("qualifyingPoints").asLong()).isEqualTo(499);
        assertThat(api.tier(unique("nobody")).code()).isEqualTo("CUSTOMER_NOT_FOUND");
    }

    @Test
    @DisplayName(
            "AC-30 GIVEN a purchase that earned a tier WHEN 12 calendar months have passed since it THEN it no longer counts and the tier is lost, with no job having run")
    void ac30_tierWindowSlides() {
        assumeFalse(AcceptanceTarget.external(), "needs a controllable clock");
        String customer = unique("alice");
        AcceptanceTarget.clock().set(Instant.parse("2026-01-10T10:00:00Z"));
        api.earn(customer, unique("order"), "5000.00");

        AcceptanceTarget.clock().set(Instant.parse("2027-01-10T09:59:59.999999Z"));
        Response lastMoment = api.tier(customer);
        AcceptanceTarget.clock().set(Instant.parse("2027-01-10T10:00:00Z"));
        Response after = api.tier(customer);

        assertThat(lastMoment.json().path("tier").asString()).isEqualTo("Platinum");
        assertThat(lastMoment.json().has("nextTier")).isFalse();
        assertThat(after.json().has("tier")).isFalse();
        assertThat(after.json().path("qualifyingPoints").asLong()).isZero();
    }
}
