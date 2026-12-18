package com.loyaltypoints.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.loyaltypoints.support.Http.Response;
import com.loyaltypoints.support.TestApp;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The configurable offerings, each exercised through a separately configured application instance. */
@Tag("integration")
class ConfigurableExpiryIT {

    @Test
    @DisplayName("AC-16 with the 365-day offering as default, points stop being usable exactly 365 days after earning")
    void daysOfferingAsDefault() {
        try (TestApp app = TestApp.start(Map.of("loyalty.expiry.default-policy", "DAYS_365"))) {
            String customer = TestApp.unique("it-365");
            app.clock().set(Instant.parse("2027-03-15T14:30:00Z"));
            Response earned = app.http().earn(customer, TestApp.unique("order"), "60.00");

            assertThat(earned.json().path("expiresAt").asString()).isEqualTo("2028-03-14T14:30:00Z");
            assertThat(earned.json().path("expiryPolicy").path("code").asString())
                    .isEqualTo("DAYS_365");

            app.clock().set(Instant.parse("2028-03-14T14:29:59.999999Z"));
            assertThat(app.http().availablePoints(customer)).isEqualTo(60);
            app.clock().set(Instant.parse("2028-03-14T14:30:00Z"));
            assertThat(app.http().availablePoints(customer)).isZero();
        }
    }

    @Test
    @DisplayName("AC-16 instant offering with ROLL_FORWARD in New York: 29 Feb rolls to 1 Mar at the same local time")
    void instantOfferingWithRollForwardAndZone() {
        try (TestApp app = TestApp.start(Map.of(
                "loyalty.expiry.default-policy", "CALENDAR_12M_INSTANT",
                "loyalty.expiry.month-end-rule", "ROLL_FORWARD",
                "loyalty.expiry.zone", "America/New_York"))) {
            String customer = TestApp.unique("it-roll");
            app.clock().set(Instant.parse("2028-02-29T15:00:00Z")); // 10:00 in New York
            Response earned = app.http().earn(customer, TestApp.unique("order"), "10.00");

            assertThat(earned.json().path("expiresAt").asString()).isEqualTo("2029-03-01T15:00:00Z");
            assertThat(earned.json().path("expiryPolicy").path("monthEndRule").asString())
                    .isEqualTo("ROLL_FORWARD");
            assertThat(earned.json().path("expiryPolicy").path("zone").asString())
                    .isEqualTo("America/New_York");
        }
    }

    @Test
    @DisplayName("AC-17 PROSPECTIVE: points earned under an earlier policy keep the expiry they were given")
    void prospectiveKeepsStoredExpiry() {
        String customer = TestApp.unique("it-prosp");
        Instant earnedAt = Instant.parse("2027-03-15T14:30:00Z");
        try (TestApp before = TestApp.start(Map.of("loyalty.expiry.default-policy", "DAYS_365"))) {
            before.clock().set(earnedAt);
            before.http().earn(customer, TestApp.unique("order"), "60.00"); // expires 2028-03-14T14:30Z
        }
        // The deployment now switches to the end-of-day offering (would be 2028-03-16T00:00Z).
        try (TestApp after = TestApp.start(Map.of("loyalty.expiry.default-policy", "CALENDAR_12M_END_OF_DAY"))) {
            after.clock().set(Instant.parse("2028-03-14T20:00:00Z"));
            assertThat(after.http().availablePoints(customer)).isZero();
        }
    }

    @Test
    @DisplayName("AC-17 RETROACTIVE: the same points are re-evaluated under the policy configured now")
    void retroactiveRecomputesExpiry() {
        String customer = TestApp.unique("it-retro");
        Instant earnedAt = Instant.parse("2027-03-15T14:30:00Z");
        try (TestApp before = TestApp.start(Map.of("loyalty.expiry.default-policy", "DAYS_365"))) {
            before.clock().set(earnedAt);
            before.http().earn(customer, TestApp.unique("order"), "60.00");
        }
        try (TestApp after = TestApp.start(Map.of(
                "loyalty.expiry.default-policy", "CALENDAR_12M_END_OF_DAY",
                "loyalty.expiry.policy-change-mode", "RETROACTIVE"))) {
            after.clock().set(Instant.parse("2028-03-14T20:00:00Z"));
            assertThat(after.http().availablePoints(customer)).isEqualTo(60);
            assertThat(after.http()
                            .balance(customer)
                            .json()
                            .path("nextExpiry")
                            .path("expiresAt")
                            .asString())
                    .isEqualTo("2028-03-16T00:00:00Z");
            assertThat(after.http().redeem(customer, "retro-1", "free-coffee").status())
                    .isEqualTo(201);

            after.clock().set(Instant.parse("2028-03-16T00:00:00Z"));
            assertThat(after.http().availablePoints(customer)).isZero();
        }
    }
}
