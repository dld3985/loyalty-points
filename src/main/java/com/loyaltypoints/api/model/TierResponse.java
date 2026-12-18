package com.loyaltypoints.api.model;

import com.loyaltypoints.service.Results.TierResult;
import java.time.Instant;

/** A customer's tier right now. Schema {@code TierResult}. */
public record TierResponse(
        String customerId,
        String tier,
        long qualifyingPoints,
        Instant qualifyingSince,
        Instant asOf,
        NextTier nextTier) {

    /** The tier above, and what it still takes. Absent at the top. */
    public record NextTier(String tier, long pointsNeeded) {}

    public static TierResponse from(TierResult result) {
        return new TierResponse(
                result.customerId(),
                result.tier(),
                result.qualifyingPoints(),
                result.qualifyingSince(),
                result.asOf(),
                result.nextTier() == null
                        ? null
                        : new NextTier(
                                result.nextTier().tier(), result.nextTier().pointsNeeded()));
    }
}
