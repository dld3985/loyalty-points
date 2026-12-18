package com.loyaltypoints.api.model;

import com.loyaltypoints.service.History.ActivityView;
import java.math.BigDecimal;
import java.time.Instant;

/** A journal entry with what caused it spelled out. Schema {@code ActivityEntry}. */
public record ActivityItem(
        long entryId,
        String type,
        long points,
        Instant createdAt,
        String description,
        Purchase purchase,
        Redemption redemption,
        Refund refund) {

    public record Purchase(String purchaseId, BigDecimal amount, String currency) {}

    public record Redemption(long redemptionId, String rewardCode, String rewardName) {}

    public record Refund(String refundId, BigDecimal amount, String currency) {}

    public static ActivityItem from(ActivityView entry) {
        return new ActivityItem(
                entry.entryId(),
                entry.type(),
                entry.points(),
                entry.createdAt(),
                entry.description(),
                entry.purchase() == null
                        ? null
                        : new Purchase(
                                entry.purchase().purchaseId(),
                                entry.purchase().amount(),
                                entry.purchase().currency()),
                entry.redemption() == null
                        ? null
                        : new Redemption(
                                entry.redemption().redemptionId(),
                                entry.redemption().rewardCode(),
                                entry.redemption().rewardName()),
                entry.refund() == null
                        ? null
                        : new Refund(
                                entry.refund().refundId(),
                                entry.refund().amount(),
                                entry.refund().currency()));
    }
}
