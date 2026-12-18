package com.loyaltypoints.api.model;

import com.loyaltypoints.service.Results.AllocationView;
import java.time.Instant;
import java.util.List;

/** Points taken from one grant by a redemption or a refund. Schema {@code Allocation}. */
public record PointAllocation(long grantId, long points, Instant expiresAt) {

    public static List<PointAllocation> from(List<AllocationView> allocations) {
        return allocations.stream()
                .map(a -> new PointAllocation(a.grantId(), a.points(), a.expiresAt()))
                .toList();
    }
}
