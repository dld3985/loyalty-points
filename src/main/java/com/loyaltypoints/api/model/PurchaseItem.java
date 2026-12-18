package com.loyaltypoints.api.model;

import com.loyaltypoints.service.History.PurchaseView;
import java.math.BigDecimal;
import java.time.Instant;

/** A purchase in a customer's history. Schema {@code PurchaseRecord}. */
public record PurchaseItem(
        String purchaseId,
        BigDecimal amount,
        String currency,
        Instant occurredAt,
        Instant recordedAt,
        long pointsEarned,
        String earnRule,
        BigDecimal refundedAmount,
        long pointsReversed) {

    public static PurchaseItem from(PurchaseView purchase) {
        return new PurchaseItem(
                purchase.purchaseId(),
                purchase.amount(),
                purchase.currency(),
                purchase.occurredAt(),
                purchase.recordedAt(),
                purchase.pointsEarned(),
                purchase.earnRule(),
                purchase.refundedAmount(),
                purchase.pointsReversed());
    }
}
