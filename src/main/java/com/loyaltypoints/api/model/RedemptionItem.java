package com.loyaltypoints.api.model;

import com.loyaltypoints.service.History.RedemptionView;
import java.time.Instant;
import java.util.List;

/** A redemption in a customer's history. Schema {@code RedemptionRecord}. */
public record RedemptionItem(
        long redemptionId,
        String rewardCode,
        long pointsSpent,
        String idempotencyKey,
        Instant redeemedAt,
        List<PointAllocation> allocations) {

    public static RedemptionItem from(RedemptionView redemption) {
        return new RedemptionItem(
                redemption.redemptionId(),
                redemption.rewardCode(),
                redemption.pointsSpent(),
                redemption.idempotencyKey(),
                redemption.redeemedAt(),
                PointAllocation.from(redemption.allocations()));
    }
}
