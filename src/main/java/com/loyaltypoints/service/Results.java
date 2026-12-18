package com.loyaltypoints.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** What the operations return to their caller. The API layer translates these into its own model. */
public final class Results {

    private Results() {}

    public record PolicyRef(String code, int version, String zone, String monthEndRule) {}

    /** {@code expiresAt} is exclusive: points are redeemable strictly before it. Null when no points were earned. */
    public record PurchaseResult(
            String purchaseId,
            String customerId,
            BigDecimal amount,
            String currency,
            long pointsEarned,
            String earnRule,
            Instant recordedAt,
            Instant expiresAt,
            PolicyRef expiryPolicy,
            long pointsAppliedToDebt,
            boolean replayed) {}

    public record NextExpiry(long points, Instant expiresAt) {}

    /** {@code debtPoints} is what refunds left owing; {@code netPoints} is available less debt, and can be negative. */
    public record BalanceResult(
            String customerId,
            long availablePoints,
            long debtPoints,
            long netPoints,
            Instant asOf,
            NextExpiry nextExpiry) {}

    /** Where the points a refund reversed were found. The four add up to {@code pointsReversed}. */
    public record RefundBreakdown(long fromThisPurchase, long alreadyExpired, long fromOtherPoints, long addedToDebt) {}

    /** {@code availablePoints} and {@code debtPoints} are the balance at the time of this response. */
    public record RefundResult(
            String refundId,
            String purchaseId,
            String customerId,
            BigDecimal amount,
            String currency,
            BigDecimal refundedTotal,
            BigDecimal purchaseAmount,
            long pointsReversed,
            RefundBreakdown breakdown,
            long availablePoints,
            long debtPoints,
            Instant refundedAt,
            boolean replayed) {}

    public record NextTier(String tier, long pointsNeeded) {}

    public record TierLevel(String name, long minimumPoints) {}

    /** The program this deployment runs. {@code tiers} is empty for a program without tiers. */
    public record ProgramResult(
            String name,
            String currency,
            long pointsPerUnit,
            String earnRule,
            String expiryPolicy,
            String expiryZone,
            String monthEndRule,
            String policyChangeMode,
            int tierWindowMonths,
            List<TierLevel> tiers) {}

    /**
     * {@code tier} is absent below the program's lowest level; {@code nextTier} is absent at
     * the highest, and in a program without tiers. Purchases recorded after
     * {@code qualifyingSince} count.
     */
    public record TierResult(
            String customerId,
            String tier,
            long qualifyingPoints,
            Instant qualifyingSince,
            Instant asOf,
            NextTier nextTier) {}

    public record RewardView(String code, String name, long costPoints) {}

    public record AllocationView(long grantId, long points, Instant expiresAt) {}

    /** {@code availablePoints} is the balance at the time of this response. */
    public record RedemptionResult(
            long redemptionId,
            String customerId,
            String rewardCode,
            long pointsSpent,
            Instant redeemedAt,
            List<AllocationView> allocations,
            long availablePoints,
            boolean replayed) {}
}
