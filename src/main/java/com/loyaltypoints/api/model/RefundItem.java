package com.loyaltypoints.api.model;

import com.loyaltypoints.service.History.RefundView;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** A refund in a customer's history. Schema {@code RefundRecord}. */
public record RefundItem(
        String refundId,
        String purchaseId,
        BigDecimal amount,
        String currency,
        long pointsReversed,
        RefundBreakdownModel breakdown,
        Instant refundedAt,
        List<PointAllocation> allocations) {

    public static RefundItem from(RefundView refund) {
        return new RefundItem(
                refund.refundId(),
                refund.purchaseId(),
                refund.amount(),
                refund.currency(),
                refund.pointsReversed(),
                RefundBreakdownModel.from(refund.breakdown()),
                refund.refundedAt(),
                PointAllocation.from(refund.allocations()));
    }
}
