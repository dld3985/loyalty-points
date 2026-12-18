package com.loyaltypoints.api.model;

import com.loyaltypoints.service.Results.BalanceResult;
import java.time.Instant;

/** A customer's points right now. Schema {@code BalanceResult}. */
public record BalanceResponse(
        String customerId, long availablePoints, long debtPoints, long netPoints, Instant asOf, NextExpiry nextExpiry) {

    /** The points that expire soonest. */
    public record NextExpiry(long points, Instant expiresAt) {}

    public static BalanceResponse from(BalanceResult result) {
        return new BalanceResponse(
                result.customerId(),
                result.availablePoints(),
                result.debtPoints(),
                result.netPoints(),
                result.asOf(),
                result.nextExpiry() == null
                        ? null
                        : new NextExpiry(
                                result.nextExpiry().points(),
                                result.nextExpiry().expiresAt()));
    }
}
