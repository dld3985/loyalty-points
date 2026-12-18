package com.loyaltypoints.api.model;

import com.loyaltypoints.service.Results.RewardView;
import java.util.List;

/** The rewards that can be redeemed now, cheapest first. Schema {@code RewardList}. */
public record RewardListResponse(List<RewardResponse> items) {

    public static RewardListResponse from(List<RewardView> rewards) {
        return new RewardListResponse(rewards.stream().map(RewardResponse::from).toList());
    }
}
