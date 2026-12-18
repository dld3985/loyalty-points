package com.loyaltypoints.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.loyaltypoints.domain.PointsLedgerRules.Allocation;
import com.loyaltypoints.domain.PointsLedgerRules.UsableGrant;
import com.loyaltypoints.domain.RefundRules.Reversal;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** How many points a refund reverses, and where they are found. */
class RefundRulesTest {

    private static final PointsCalculator ONE_PER_DOLLAR =
            new PointsCalculator(new CurrencyPolicy("USD", new BigDecimal("1000000.00")), 1);
    private static final Instant EARNED = Instant.parse("2026-03-15T14:30:00Z");

    private static UsableGrant usable(long id, long points, String expiresAt) {
        return new UsableGrant(id, points, EARNED, Instant.parse(expiresAt));
    }

    @ParameterizedTest
    @DisplayName(
            "AC-25 a refund reverses the difference between what the purchase earned and what its remaining amount would earn")
    @CsvSource({
        // purchase, refunded before, this refund, still credited, expected reversal (amounts in cents)
        "5099,    0,   99, 50,  0", // 50.99 -> 50.00 still earns 50
        "5099,   99,  100, 50,  1", // 50.00 -> 49.00
        "5099,    0, 5099, 50, 50", // full refund
        "5099,    0,  100, 50,  1", // 50.99 -> 49.99
        "5099, 5000,   99,  0,  0", // nothing left to reverse
        "99,      0,   99,  0,  0", // a purchase that earned nothing
        "10000,   0, 2550, 100, 26"
    }) // 100.00 -> 74.50 earns 74
    void refundReversesWhatTheRemainingAmountNoLongerEarns(
            long purchase, long refundedBefore, long refund, long credited, long expected) {
        assertThat(RefundRules.pointsToReverse(ONE_PER_DOLLAR, purchase, refundedBefore, refund, credited))
                .isEqualTo(expected);
    }

    @Test
    @DisplayName(
            "AC-25 a refund never reverses more points than the purchase still has credited, and never accepts more than is left of it")
    void refundIsBounded() {
        // Credited fewer points than today's rule would give (the earn rate was changed since).
        assertThat(RefundRules.pointsToReverse(ONE_PER_DOLLAR, 10_000, 0, 10_000, 40))
                .isEqualTo(40);
        assertThat(RefundRules.pointsToReverse(ONE_PER_DOLLAR, 10_000, 0, 5_000, 40))
                .isZero();
        assertThatThrownBy(() -> RefundRules.pointsToReverse(ONE_PER_DOLLAR, 10_000, 6_000, 4_001, 100))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RefundRules.pointsToReverse(ONE_PER_DOLLAR, 10_000, 0, 0, 100))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("AC-24 points are taken from the refunded purchase's own unspent points first")
    void ownPointsFirst() {
        Reversal reversal = RefundRules.settle(30, 80, false, List.of(usable(9, 500, "2027-01-01T00:00:00Z")));

        assertThat(reversal).isEqualTo(new Reversal(30, 30, 0, List.of(), 0));
    }

    @Test
    @DisplayName(
            "AC-26 when the purchase's points were spent, the rest comes from other points closest to expiry first, and what is still missing becomes debt")
    void spentPointsComeFromOtherPointsThenDebt() {
        List<UsableGrant> others =
                List.of(usable(2, 20, "2027-01-01T00:00:00Z"), usable(3, 15, "2027-06-01T00:00:00Z"));

        Reversal covered = RefundRules.settle(100, 70, false, others);
        Reversal short25 = RefundRules.settle(100, 40, false, others);

        assertThat(covered.fromPurchase()).isEqualTo(70);
        assertThat(covered.fromOtherPoints())
                .containsExactly(
                        new Allocation(2, 20, Instant.parse("2027-01-01T00:00:00Z")),
                        new Allocation(3, 10, Instant.parse("2027-06-01T00:00:00Z")));
        assertThat(covered.toDebt()).isZero();
        assertThat(short25.fromOther()).isEqualTo(35);
        assertThat(short25.toDebt()).isEqualTo(25);
    }

    @Test
    @DisplayName(
            "AC-27 points that expired unused are written off: nothing is taken elsewhere and nothing is owed for them")
    void expiredUnusedPointsAreNotOwed() {
        List<UsableGrant> others = List.of(usable(2, 500, "2027-01-01T00:00:00Z"));

        Reversal allExpired = RefundRules.settle(60, 60, true, others);
        // 40 of the 60 were spent before the rest expired: the spent 40 are still owed.
        Reversal partlySpent = RefundRules.settle(60, 20, true, others);

        assertThat(allExpired).isEqualTo(new Reversal(60, 0, 60, List.of(), 0));
        assertThat(partlySpent.alreadyExpired()).isEqualTo(20);
        assertThat(partlySpent.fromPurchase()).isZero();
        assertThat(partlySpent.fromOther()).isEqualTo(40);
        assertThat(partlySpent.toDebt()).isZero();
    }

    @Test
    @DisplayName(
            "AC-24..27 whatever the inputs, the parts of a reversal add up to it and no grant gives more than it has")
    void reversalInvariants() {
        Random random = new Random(20261217);
        for (int round = 0; round < 500; round++) {
            List<UsableGrant> others = new ArrayList<>();
            for (int i = 0; i < random.nextInt(5); i++) {
                others.add(usable(i + 2, 1 + random.nextInt(60), "2027-0" + (1 + i) + "-01T00:00:00Z"));
            }
            long reversed = random.nextInt(200);
            long ownRemaining = random.nextInt(120);
            boolean ownExpired = random.nextBoolean();

            Reversal reversal = RefundRules.settle(reversed, ownRemaining, ownExpired, others);

            assertThat(reversal.fromPurchase() + reversal.alreadyExpired() + reversal.fromOther() + reversal.toDebt())
                    .isEqualTo(reversed);
            assertThat(reversal.fromPurchase() + reversal.alreadyExpired()).isLessThanOrEqualTo(ownRemaining);
            for (Allocation allocation : reversal.fromOtherPoints()) {
                long inGrant = others.get((int) allocation.grantId() - 2).remainingPoints();
                assertThat(allocation.points()).isBetween(1L, inGrant);
            }
            if (reversal.toDebt() > 0) {
                assertThat(reversal.fromOther())
                        .as("debt only once every other point is gone")
                        .isEqualTo(PointsLedgerRules.total(others));
            }
        }
    }
}
