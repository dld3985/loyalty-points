package com.loyaltypoints.domain;

/** Whether a change of expiry policy touches points that were already earned. */
public enum PolicyChangeMode {
    /** Points keep the expiry instant stored when they were earned. */
    PROSPECTIVE,
    /** Expiry is recomputed from the earn instant under the policy configured now. */
    RETROACTIVE
}
