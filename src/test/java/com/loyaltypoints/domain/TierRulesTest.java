package com.loyaltypoints.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.loyaltypoints.domain.TierRules.Level;
import com.loyaltypoints.domain.TierRules.Standing;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** A program's tiers: who holds which, and how far back purchases count. */
class TierRulesTest {

    private static final List<Level> EXAMPLE =
            List.of(new Level("Silver", 500), new Level("Gold", 2000), new Level("Platinum", 5000));

    @ParameterizedTest
    @DisplayName("AC-29 tiers start exactly at their thresholds, and the next tier says how many points are missing")
    @CsvSource(
            nullValues = "-",
            value = {
                "0,    -,        Silver,   500",
                "499,  -,        Silver,   1",
                "500,  Silver,   Gold,     1500",
                "1999, Silver,   Gold,     1",
                "2000, Gold,     Platinum, 3000",
                "4999, Gold,     Platinum, 1",
                "5000, Platinum, -,        -",
                "90000, Platinum, -,       -"
            })
    void tierBoundaries(long qualifying, String tier, String next, Long missing) {
        assertThat(new TierRules(EXAMPLE).standing(qualifying))
                .isEqualTo(new Standing(tier, qualifying, next, missing));
    }

    @Test
    @DisplayName("AC-37 a program's tiers are its own: any names, any number, a tier everyone has, or none at all")
    void tiersAreTheProgramsOwn() {
        TierRules five = new TierRules(List.of(
                new Level("Member", 0),
                new Level("Bronze star", 10),
                new Level("Étoile d'argent", 250),
                new Level("金", 1000),
                new Level("Founder's circle", 100_000)));
        TierRules none = new TierRules(List.of());

        assertThat(five.standing(0)).isEqualTo(new Standing("Member", 0, "Bronze star", 10L));
        assertThat(five.standing(999)).isEqualTo(new Standing("Étoile d'argent", 999, "金", 1L));
        assertThat(five.standing(100_000)).isEqualTo(new Standing("Founder's circle", 100_000, null, null));
        assertThat(none.standing(5_000)).isEqualTo(new Standing(null, 5_000, null, null));
        assertThat(none.levels()).isEmpty();
    }

    @Test
    @DisplayName("AC-18 tier levels that are unnamed, named twice, negative or not increasing are refused")
    void tierLevelsMustBeNamedAndIncrease() {
        assertThatThrownBy(() -> new TierRules(List.of(new Level("Silver", 500), new Level("Gold", 500))))
                .hasMessageContaining("loyalty.tiers.levels");
        assertThatThrownBy(() -> new TierRules(List.of(new Level("Gold", 2000), new Level("Silver", 500))))
                .hasMessageContaining("must increase");
        assertThatThrownBy(() -> new TierRules(List.of(new Level("Silver", -1))))
                .hasMessageContaining("loyalty.tiers.levels");
        assertThatThrownBy(() -> new TierRules(List.of(new Level("Silver", 1), new Level("SILVER", 2))))
                .hasMessageContaining("used twice");
        assertThatThrownBy(() -> new TierRules(List.of(new Level(" ", 1)))).hasMessageContaining("needs a name");
        assertThatThrownBy(() -> new TierRules(List.of(new Level(null, 1)))).hasMessageContaining("needs a name");
    }

    @Test
    @DisplayName("AC-30 the tier window is calendar months in the configured zone, with a short month clamped")
    void tierWindowStart() {
        assertThat(TierRules.windowStart(Instant.parse("2027-01-10T10:00:00Z"), ZoneOffset.UTC, 12))
                .isEqualTo(Instant.parse("2026-01-10T10:00:00Z"));
        assertThat(TierRules.windowStart(Instant.parse("2027-03-31T12:00:00Z"), ZoneOffset.UTC, 1))
                .isEqualTo(Instant.parse("2027-02-28T12:00:00Z"));
        // 02:30 on 15 June in New York is 06:30 UTC in summer and 07:30 UTC the previous December.
        assertThat(TierRules.windowStart(Instant.parse("2027-06-15T06:30:00Z"), ZoneId.of("America/New_York"), 6))
                .isEqualTo(Instant.parse("2026-12-15T07:30:00Z"));
    }
}
