package com.loyaltypoints.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.loyaltypoints.domain.ExpiryPolicy.Boundary;
import com.loyaltypoints.domain.ExpiryPolicy.PeriodUnit;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ExpiryCalculatorTest {

    private static final ExpiryPolicy END_OF_DAY =
            new ExpiryPolicy("CALENDAR_12M_END_OF_DAY", 1, PeriodUnit.MONTHS, 12, Boundary.END_OF_DAY);
    private static final ExpiryPolicy INSTANT =
            new ExpiryPolicy("CALENDAR_12M_INSTANT", 1, PeriodUnit.MONTHS, 12, Boundary.INSTANT);
    private static final ExpiryPolicy DAYS_365 =
            new ExpiryPolicy("DAYS_365", 1, PeriodUnit.DAYS, 365, Boundary.INSTANT);

    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");

    private final ExpiryCalculator utcClamp = new ExpiryCalculator(ZoneOffset.UTC, MonthEndRule.CLAMP);
    private final ExpiryCalculator utcRoll = new ExpiryCalculator(ZoneOffset.UTC, MonthEndRule.ROLL_FORWARD);

    private static Instant at(String iso) {
        return Instant.parse(iso);
    }

    @Test
    @DisplayName("AC-14 default offering: usable through the end of the UTC day 12 calendar months later")
    void endOfDayOffering() {
        assertThat(utcClamp.expiresAt(END_OF_DAY, at("2026-03-15T14:30:00Z"))).isEqualTo(at("2027-03-16T00:00:00Z"));
        assertThat(utcClamp.expiresAt(END_OF_DAY, at("2026-03-15T00:00:00Z"))).isEqualTo(at("2027-03-16T00:00:00Z"));
        assertThat(utcClamp.expiresAt(END_OF_DAY, at("2026-03-15T23:59:59.999999Z")))
                .isEqualTo(at("2027-03-16T00:00:00Z"));
    }

    @Test
    @DisplayName("AC-16 instant offering: 12 calendar months later at the same time of day")
    void instantOffering() {
        assertThat(utcClamp.expiresAt(INSTANT, at("2026-03-15T14:30:00Z"))).isEqualTo(at("2027-03-15T14:30:00Z"));
    }

    @Test
    @DisplayName("AC-16 365-day offering: one day earlier than 12 calendar months when the span has a leap day")
    void daysOffering() {
        assertThat(utcClamp.expiresAt(DAYS_365, at("2026-03-15T14:30:00Z"))).isEqualTo(at("2027-03-15T14:30:00Z"));
        assertThat(utcClamp.expiresAt(DAYS_365, at("2027-03-15T14:30:00Z"))).isEqualTo(at("2028-03-14T14:30:00Z"));
        assertThat(utcClamp.expiresAt(INSTANT, at("2027-03-15T14:30:00Z"))).isEqualTo(at("2028-03-15T14:30:00Z"));
    }

    @Test
    @DisplayName("AC-16 leap day, CLAMP: 29 Feb + 12 months is 28 Feb")
    void leapDayClamp() {
        assertThat(utcClamp.expiresAt(INSTANT, at("2028-02-29T10:00:00Z"))).isEqualTo(at("2029-02-28T10:00:00Z"));
        assertThat(utcClamp.expiresAt(END_OF_DAY, at("2028-02-29T10:00:00Z"))).isEqualTo(at("2029-03-01T00:00:00Z"));
    }

    @Test
    @DisplayName("AC-16 leap day, ROLL_FORWARD: 29 Feb + 12 months is 1 Mar")
    void leapDayRollForward() {
        assertThat(utcRoll.expiresAt(INSTANT, at("2028-02-29T10:00:00Z"))).isEqualTo(at("2029-03-01T10:00:00Z"));
        assertThat(utcRoll.expiresAt(END_OF_DAY, at("2028-02-29T10:00:00Z"))).isEqualTo(at("2029-03-02T00:00:00Z"));
    }

    @Test
    @DisplayName("AC-16 the month-end rule changes nothing for days that exist in the target month")
    void rollForwardOnlyAppliesWhenTheDayIsMissing() {
        assertThat(utcRoll.expiresAt(INSTANT, at("2026-01-31T08:00:00Z"))).isEqualTo(at("2027-01-31T08:00:00Z"));
        assertThat(utcRoll.expiresAt(INSTANT, at("2027-02-28T08:00:00Z"))).isEqualTo(at("2028-02-28T08:00:00Z"));
    }

    @Test
    @DisplayName("AC-16 the zone decides which calendar day a purchase belongs to")
    void zoneDecidesTheCalendarDay() {
        Instant earned = at("2026-03-16T02:00:00Z"); // 15 March, 22:00 in New York
        assertThat(utcClamp.expiresAt(END_OF_DAY, earned)).isEqualTo(at("2027-03-17T00:00:00Z"));
        assertThat(new ExpiryCalculator(NEW_YORK, MonthEndRule.CLAMP).expiresAt(END_OF_DAY, earned))
                .isEqualTo(at("2027-03-16T04:00:00Z")); // midnight ending 15 March, New York daylight time
    }

    @Test
    @DisplayName("AC-16 a local time that does not exist on the expiry day moves forward by the gap")
    void daylightSavingGap() {
        Instant earned = at("2026-03-14T06:30:00Z"); // 02:30 in New York
        // 14 March 2027 02:30 does not exist in New York (clocks jump 02:00 -> 03:00).
        assertThat(new ExpiryCalculator(NEW_YORK, MonthEndRule.CLAMP).expiresAt(INSTANT, earned))
                .isEqualTo(at("2027-03-14T07:30:00Z"));
    }

    @Test
    @DisplayName("Expiry is always after the earn instant")
    void expiryIsAfterEarning() {
        for (ExpiryPolicy policy : new ExpiryPolicy[] {END_OF_DAY, INSTANT, DAYS_365}) {
            Instant earned = at("2026-12-31T23:59:59.999999Z");
            assertThat(utcClamp.expiresAt(policy, earned)).isAfter(earned);
        }
    }
}
