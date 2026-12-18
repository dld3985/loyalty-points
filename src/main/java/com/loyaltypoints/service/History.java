package com.loyaltypoints.service;

import com.loyaltypoints.service.Results.AllocationView;
import com.loyaltypoints.service.Results.PolicyRef;
import com.loyaltypoints.service.Results.RefundBreakdown;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * What the history views return: what is recorded for a customer, as it is stored. Nothing
 * here is computed that the write operations did not already store, except a grant's
 * {@code status} and effective expiry. The API layer translates these into its own model.
 */
public final class History {

    private History() {}

    /**
     * One page, newest first. {@code nextBefore} is absent on the last page; otherwise sending it
     * back as {@code before} returns the page that follows.
     */
    public record Page<T>(String customerId, Instant asOf, List<T> items, Long nextBefore) {}

    /** {@code refundedAmount} and {@code pointsReversed} are what refunds have taken from the purchase so far. */
    public record PurchaseView(
            String purchaseId,
            BigDecimal amount,
            String currency,
            Instant occurredAt,
            Instant recordedAt,
            long pointsEarned,
            String earnRule,
            BigDecimal refundedAmount,
            long pointsReversed) {}

    /** EXPIRED: points were left when the grant expired, and are lost. USED_UP: nothing is left. */
    public enum GrantStatus {
        AVAILABLE,
        USED_UP,
        EXPIRED
    }

    /**
     * One grant of points. What was granted is always what remains plus what redemptions,
     * refunds and debt repayments took: {@code points = remainingPoints + redeemedPoints +
     * refundedPoints + debtRepaidPoints}.
     */
    public record GrantView(
            long grantId,
            String purchaseId,
            long points,
            long remainingPoints,
            GrantStatus status,
            long redeemedPoints,
            long refundedPoints,
            long debtRepaidPoints,
            Instant earnedAt,
            Instant expiresAt,
            PolicyRef expiryPolicy) {}

    public record RedemptionView(
            long redemptionId,
            String rewardCode,
            long pointsSpent,
            String idempotencyKey,
            Instant redeemedAt,
            List<AllocationView> allocations) {}

    /** {@code allocations} are the grants the refund took points from; debt has no grant. */
    public record RefundView(
            String refundId,
            String purchaseId,
            BigDecimal amount,
            String currency,
            long pointsReversed,
            RefundBreakdown breakdown,
            Instant refundedAt,
            List<AllocationView> allocations) {}

    public enum DebtChange {
        OWED,
        REPAID
    }

    /**
     * OWED: positive points, with the refund that left them owing. REPAID: negative points,
     * with the grant that paid and the purchase that earned that grant.
     */
    public record DebtView(
            long entryId,
            DebtChange type,
            long points,
            String refundId,
            Long grantId,
            String purchaseId,
            Instant createdAt) {}

    /** A journal entry as stored: signed points and the ids of what caused it. */
    public record LedgerView(
            long entryId,
            String type,
            long points,
            String purchaseId,
            Long redemptionId,
            String refundId,
            Instant createdAt) {}

    public record PurchaseSource(String purchaseId, BigDecimal amount, String currency) {}

    public record RedemptionSource(long redemptionId, String rewardCode, String rewardName) {}

    public record RefundSource(String refundId, BigDecimal amount, String currency) {}

    /** A journal entry with what caused it spelled out. A REFUND entry has both its refund and its purchase. */
    public record ActivityView(
            long entryId,
            String type,
            long points,
            Instant createdAt,
            String description,
            PurchaseSource purchase,
            RedemptionSource redemption,
            RefundSource refund) {}

    public record CustomerView(String customerId, Instant createdAt) {}

    /** In customer id order. {@code nextAfter} is absent on the last page; otherwise send it back as {@code after}. */
    public record CustomerPage(Instant asOf, List<CustomerView> items, String nextAfter) {}
}
