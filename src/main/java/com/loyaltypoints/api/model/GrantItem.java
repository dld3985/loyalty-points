package com.loyaltypoints.api.model;

import com.loyaltypoints.service.History.GrantView;
import java.time.Instant;

/** A grant of points, with what is left in it and where the rest went. Schema {@code Grant}. */
public record GrantItem(
        long grantId,
        String purchaseId,
        long points,
        long remainingPoints,
        String status,
        long redeemedPoints,
        long refundedPoints,
        long debtRepaidPoints,
        Instant earnedAt,
        Instant expiresAt,
        ExpiryPolicyRef expiryPolicy) {

    public static GrantItem from(GrantView grant) {
        return new GrantItem(
                grant.grantId(),
                grant.purchaseId(),
                grant.points(),
                grant.remainingPoints(),
                grant.status().name(),
                grant.redeemedPoints(),
                grant.refundedPoints(),
                grant.debtRepaidPoints(),
                grant.earnedAt(),
                grant.expiresAt(),
                ExpiryPolicyRef.from(grant.expiryPolicy()));
    }
}
