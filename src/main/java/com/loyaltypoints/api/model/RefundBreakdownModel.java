package com.loyaltypoints.api.model;

import com.loyaltypoints.service.Results.RefundBreakdown;

/** Where the points a refund reversed were found. The four add up to what was reversed. */
public record RefundBreakdownModel(long fromThisPurchase, long alreadyExpired, long fromOtherPoints, long addedToDebt) {

    public static RefundBreakdownModel from(RefundBreakdown breakdown) {
        return new RefundBreakdownModel(
                breakdown.fromThisPurchase(),
                breakdown.alreadyExpired(),
                breakdown.fromOtherPoints(),
                breakdown.addedToDebt());
    }
}
