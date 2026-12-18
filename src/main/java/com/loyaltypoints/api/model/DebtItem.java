package com.loyaltypoints.api.model;

import com.loyaltypoints.service.History.DebtView;
import java.time.Instant;

/** A change to what a customer owes. Schema {@code DebtEntry}. */
public record DebtItem(
        long entryId, String type, long points, String refundId, Long grantId, String purchaseId, Instant createdAt) {

    public static DebtItem from(DebtView entry) {
        return new DebtItem(
                entry.entryId(),
                entry.type().name(),
                entry.points(),
                entry.refundId(),
                entry.grantId(),
                entry.purchaseId(),
                entry.createdAt());
    }
}
