package com.loyaltypoints.api.model;

import com.loyaltypoints.service.Results.PurchaseResult;
import java.math.BigDecimal;
import java.time.Instant;

/** Answer to "record a purchase". Schema {@code PurchaseResult}. */
public record PurchaseResponse(
        String purchaseId,
        String customerId,
        BigDecimal amount,
        String currency,
        long pointsEarned,
        String earnRule,
        Instant recordedAt,
        Instant expiresAt,
        ExpiryPolicyRef expiryPolicy,
        long pointsAppliedToDebt,
        boolean replayed) {

    public static PurchaseResponse from(PurchaseResult result) {
        return new PurchaseResponse(
                result.purchaseId(),
                result.customerId(),
                result.amount(),
                result.currency(),
                result.pointsEarned(),
                result.earnRule(),
                result.recordedAt(),
                result.expiresAt(),
                ExpiryPolicyRef.from(result.expiryPolicy()),
                result.pointsAppliedToDebt(),
                result.replayed());
    }
}
