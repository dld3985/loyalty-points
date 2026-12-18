package com.loyaltypoints.api.model;

import com.loyaltypoints.service.Results.RefundResult;
import java.math.BigDecimal;
import java.time.Instant;

/** Answer to "refund a purchase". Schema {@code RefundResult}. */
public record RefundResponse(
        String refundId,
        String purchaseId,
        String customerId,
        BigDecimal amount,
        String currency,
        BigDecimal refundedTotal,
        BigDecimal purchaseAmount,
        long pointsReversed,
        RefundBreakdownModel breakdown,
        long availablePoints,
        long debtPoints,
        Instant refundedAt,
        boolean replayed) {

    public static RefundResponse from(RefundResult result) {
        return new RefundResponse(
                result.refundId(),
                result.purchaseId(),
                result.customerId(),
                result.amount(),
                result.currency(),
                result.refundedTotal(),
                result.purchaseAmount(),
                result.pointsReversed(),
                RefundBreakdownModel.from(result.breakdown()),
                result.availablePoints(),
                result.debtPoints(),
                result.refundedAt(),
                result.replayed());
    }
}
