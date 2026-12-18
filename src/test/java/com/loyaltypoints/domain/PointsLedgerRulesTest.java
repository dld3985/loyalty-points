package com.loyaltypoints.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.loyaltypoints.domain.ExpiryPolicy.Boundary;
import com.loyaltypoints.domain.ExpiryPolicy.PeriodUnit;
import com.loyaltypoints.domain.PointsLedgerRules.Allocation;
import com.loyaltypoints.domain.PointsLedgerRules.UsableGrant;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PointsLedgerRulesTest {

    private static final ExpiryPolicy INSTANT =
            new ExpiryPolicy("CALENDAR_12M_INSTANT", 1, PeriodUnit.MONTHS, 12, Boundary.INSTANT);
    private static final ExpiryCalculator CALCULATOR = new ExpiryCalculator(ZoneOffset.UTC, MonthEndRule.CLAMP);
    private static final Instant EARNED = Instant.parse("2026-03-15T14:30:00Z");
    private static final Instant EXPIRES = Instant.parse("2027-03-15T14:30:00Z");

    private final PointsLedgerRules prospective =
            new PointsLedgerRules(CALCULATOR, INSTANT, PolicyChangeMode.PROSPECTIVE);

    private static UsableGrant usable(long id, long points, String expiresAt) {
        return new UsableGrant(id, points, EARNED, Instant.parse(expiresAt));
    }

    @Test
    @DisplayName("AC-14 points are usable strictly before the expiry instant: not at it, not after it")
    void expiryBoundaryIsExclusive() {
        List<OpenGrant> grants = List.of(new OpenGrant(1, 40, EARNED, EXPIRES));
        assertThat(PointsLedgerRules.total(prospective.usableAt(grants, EXPIRES.minus(1, ChronoUnit.MICROS))))
                .isEqualTo(40);
        assertThat(prospective.usableAt(grants, EXPIRES)).isEmpty();
        assertThat(prospective.usableAt(grants, EXPIRES.plus(1, ChronoUnit.MICROS)))
                .isEmpty();
    }

    @Test
    @DisplayName("AC-07 available points exclude expired and fully spent grants")
    void availableExcludesExpiredAndSpent() {
        List<OpenGrant> grants = List.of(
                new OpenGrant(1, 40, EARNED, EXPIRES),
                new OpenGrant(2, 0, EARNED, EXPIRES),
                new OpenGrant(3, 25, EARNED.minus(400, ChronoUnit.DAYS), EXPIRES.minus(400, ChronoUnit.DAYS)));
        assertThat(PointsLedgerRules.total(prospective.usableAt(grants, EARNED.plus(1, ChronoUnit.DAYS))))
                .isEqualTo(40);
    }

    @Test
    @DisplayName("AC-15 redemption consumes the points closest to expiry first")
    void earliestExpiryFirst() {
        List<UsableGrant> usable = prospective.usableAt(
                List.of(
                        new OpenGrant(1, 30, EARNED, Instant.parse("2027-09-01T00:00:00Z")),
                        new OpenGrant(2, 30, EARNED, Instant.parse("2027-04-01T00:00:00Z")),
                        new OpenGrant(3, 30, EARNED, Instant.parse("2027-06-01T00:00:00Z"))),
                EARNED);

        List<Allocation> allocations = PointsLedgerRules.allocate(usable, 50);

        assertThat(allocations)
                .extracting(Allocation::grantId, Allocation::points)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(2L, 30L), org.assertj.core.groups.Tuple.tuple(3L, 20L));
    }

    @Test
    @DisplayName("AC-15 grants with the same expiry are consumed oldest first, then by id")
    void tieBreakIsDeterministic() {
        List<UsableGrant> usable = prospective.usableAt(
                List.of(
                        new OpenGrant(9, 10, EARNED.plusSeconds(60), EXPIRES),
                        new OpenGrant(7, 10, EARNED, EXPIRES),
                        new OpenGrant(5, 10, EARNED, EXPIRES)),
                EARNED.plusSeconds(120));
        assertThat(usable).extracting(UsableGrant::id).containsExactly(5L, 7L, 9L);
    }

    @Test
    @DisplayName("AC-10 a redemption that costs more than is available is refused, with both numbers")
    void refusesOverspend() {
        List<UsableGrant> usable =
                List.of(usable(1, 30, "2027-04-01T00:00:00Z"), usable(2, 19, "2027-05-01T00:00:00Z"));
        assertThatThrownBy(() -> PointsLedgerRules.allocate(usable, 50))
                .isInstanceOfSatisfying(LoyaltyException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.INSUFFICIENT_POINTS);
                    assertThat(e.properties())
                            .containsEntry("availablePoints", 49L)
                            .containsEntry("requiredPoints", 50L);
                });
        assertThatThrownBy(() -> PointsLedgerRules.allocate(List.of(), 1)).isInstanceOf(LoyaltyException.class);
    }

    @Test
    @DisplayName("AC-09 a redemption costing exactly the available points succeeds and empties every grant")
    void exactBalanceCanBeSpent() {
        List<UsableGrant> usable =
                List.of(usable(1, 30, "2027-04-01T00:00:00Z"), usable(2, 20, "2027-05-01T00:00:00Z"));
        assertThat(PointsLedgerRules.allocate(usable, 50))
                .extracting(Allocation::points)
                .containsExactly(30L, 20L);
    }

    @Test
    @DisplayName("Allocations always sum to the cost and never take more than a grant holds")
    void allocationInvariants() {
        Random random = new Random(20261217);
        for (int round = 0; round < 500; round++) {
            List<UsableGrant> usable = new ArrayList<>();
            int count = 1 + random.nextInt(8);
            for (int i = 0; i < count; i++) {
                usable.add(new UsableGrant(
                        i, 1 + random.nextInt(200), EARNED, EXPIRES.plus(random.nextInt(300), ChronoUnit.DAYS)));
            }
            usable.sort(java.util.Comparator.comparing(UsableGrant::expiresAt).thenComparingLong(UsableGrant::id));
            long total = PointsLedgerRules.total(usable);
            long cost = 1 + random.nextLong(total);

            List<Allocation> allocations = PointsLedgerRules.allocate(usable, cost);

            assertThat(allocations.stream().mapToLong(Allocation::points).sum()).isEqualTo(cost);
            // Earliest-expiry-first: grants are taken in order, each in full except possibly the last.
            for (int i = 0; i < allocations.size(); i++) {
                assertThat(allocations.get(i).grantId()).isEqualTo(usable.get(i).id());
                assertThat(allocations.get(i).points())
                        .isBetween(1L, usable.get(i).remainingPoints());
                if (i < allocations.size() - 1) {
                    assertThat(allocations.get(i).points())
                            .isEqualTo(usable.get(i).remainingPoints());
                }
            }
        }
    }

    @Test
    @DisplayName("AC-17 PROSPECTIVE keeps the stored expiry; RETROACTIVE recomputes it under the current policy")
    void policyChangeModes() {
        // Stored under an older, shorter policy: expired 6 months after earning.
        OpenGrant grant = new OpenGrant(1, 40, EARNED, EARNED.plus(180, ChronoUnit.DAYS));
        Instant tenMonthsIn = EARNED.plus(300, ChronoUnit.DAYS);
        PointsLedgerRules retroactive = new PointsLedgerRules(CALCULATOR, INSTANT, PolicyChangeMode.RETROACTIVE);

        assertThat(prospective.usableAt(List.of(grant), tenMonthsIn)).isEmpty();
        assertThat(PointsLedgerRules.total(retroactive.usableAt(List.of(grant), tenMonthsIn)))
                .isEqualTo(40);
        assertThat(retroactive.effectiveExpiry(grant)).isEqualTo(EXPIRES);
        assertThat(prospective.effectiveExpiry(grant)).isEqualTo(grant.storedExpiresAt());
    }

    @Test
    @DisplayName("AC-17 RETROACTIVE can also shorten: a stored later expiry no longer applies")
    void retroactiveCanShorten() {
        OpenGrant grant = new OpenGrant(1, 40, EARNED, EARNED.plus(800, ChronoUnit.DAYS));
        PointsLedgerRules retroactive = new PointsLedgerRules(CALCULATOR, INSTANT, PolicyChangeMode.RETROACTIVE);
        assertThat(retroactive.usableAt(List.of(grant), EXPIRES)).isEmpty();
        assertThat(prospective.usableAt(List.of(grant), EXPIRES)).hasSize(1);
    }
}
