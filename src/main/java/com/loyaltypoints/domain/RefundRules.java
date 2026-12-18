package com.loyaltypoints.domain;

import com.loyaltypoints.domain.PointsLedgerRules.Allocation;
import com.loyaltypoints.domain.PointsLedgerRules.UsableGrant;
import java.util.List;

/**
 * What a refund does to points. Pure logic: no clock, no database.
 *
 * <p>A purchase is worth the points its amount <em>net of refunds</em> would earn, under the
 * same round-down-per-purchase rule that earned them. The points a refund reverses are found,
 * in this order: the purchase's own points that are still unspent (if those had already
 * expired, nothing more is owed for them); then the customer's other available points,
 * closest to expiry first; and whatever is still missing becomes debt.
 */
public final class RefundRules {

    /** Where the reversed points were found. The four parts add up to {@code reversed}. */
    public record Reversal(
            long reversed, long fromPurchase, long alreadyExpired, List<Allocation> fromOtherPoints, long toDebt) {

        public long fromOther() {
            return fromOtherPoints.stream().mapToLong(Allocation::points).sum();
        }
    }

    private RefundRules() {}

    /**
     * @param pointsStillCredited what the purchase earned, less what earlier refunds reversed
     * @return how many of those points this refund reverses; never more than are still credited
     */
    public static long pointsToReverse(
            PointsCalculator calculator,
            long purchaseAmountMinor,
            long refundedBeforeMinor,
            long refundMinor,
            long pointsStillCredited) {
        long remainingAmount = purchaseAmountMinor - refundedBeforeMinor - refundMinor;
        if (refundMinor <= 0 || refundedBeforeMinor < 0 || remainingAmount < 0) {
            throw new IllegalArgumentException("refund must be positive and within what is left of the purchase");
        }
        long worthAfter = Math.min(pointsStillCredited, calculator.pointsFor(remainingAmount));
        return Math.max(0, pointsStillCredited - worthAfter);
    }

    /**
     * @param ownRemaining unspent points left in the refunded purchase's own grant
     * @param ownExpired   whether that grant has expired
     * @param otherUsable  the customer's other available points, closest to expiry first
     */
    public static Reversal settle(long reversed, long ownRemaining, boolean ownExpired, List<UsableGrant> otherUsable) {
        long fromOwn = Math.min(reversed, ownRemaining);
        long owed = reversed - fromOwn;
        List<Allocation> fromOther = owed == 0 ? List.of() : PointsLedgerRules.take(otherUsable, owed);
        long covered = fromOther.stream().mapToLong(Allocation::points).sum();
        return new Reversal(reversed, ownExpired ? 0 : fromOwn, ownExpired ? fromOwn : 0, fromOther, owed - covered);
    }
}
