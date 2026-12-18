package com.loyaltypoints.api.model;

import com.loyaltypoints.service.Results.RewardView;

/** A reward that can be redeemed. Schema {@code Reward}. */
public record RewardResponse(String code, String name, long costPoints) {

    public static RewardResponse from(RewardView reward) {
        return new RewardResponse(reward.code(), reward.name(), reward.costPoints());
    }
}
