package com.loyaltypoints.api.model;

import com.loyaltypoints.service.Results.RedemptionResult;
import java.time.Instant;
import java.util.List;

/** Answer to "redeem a reward". Schema {@code RedemptionResult}. */
public record RedemptionResponse(
        long redemptionId,
        String customerId,
        String rewardCode,
        long pointsSpent,
        Instant redeemedAt,
        List<PointAllocation> allocations,
        long availablePoints,
        boolean replayed) {

    public static RedemptionResponse from(RedemptionResult result) {
        return new RedemptionResponse(
                result.redemptionId(),
                result.customerId(),
                result.rewardCode(),
                result.pointsSpent(),
                result.redeemedAt(),
                PointAllocation.from(result.allocations()),
                result.availablePoints(),
                result.replayed());
    }
}
