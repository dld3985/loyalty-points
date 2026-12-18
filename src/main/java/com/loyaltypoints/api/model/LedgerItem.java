package com.loyaltypoints.api.model;

import com.loyaltypoints.service.History.LedgerView;
import java.time.Instant;

/** A journal entry as stored. Schema {@code LedgerEntry}. */
public record LedgerItem(
        long entryId,
        String type,
        long points,
        String purchaseId,
        Long redemptionId,
        String refundId,
        Instant createdAt) {

    public static LedgerItem from(LedgerView entry) {
        return new LedgerItem(
                entry.entryId(),
                entry.type(),
                entry.points(),
                entry.purchaseId(),
                entry.redemptionId(),
                entry.refundId(),
                entry.createdAt());
    }
}
