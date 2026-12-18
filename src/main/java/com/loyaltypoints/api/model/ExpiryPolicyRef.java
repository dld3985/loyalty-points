package com.loyaltypoints.api.model;

import com.loyaltypoints.service.Results.PolicyRef;

/** The expiry rule applied to a grant of points when it was earned. */
public record ExpiryPolicyRef(String code, int version, String zone, String monthEndRule) {

    public static ExpiryPolicyRef from(PolicyRef policy) {
        return policy == null
                ? null
                : new ExpiryPolicyRef(policy.code(), policy.version(), policy.zone(), policy.monthEndRule());
    }
}
