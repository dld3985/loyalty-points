package com.loyaltypoints.domain;

import java.time.Instant;

/** Points earned from one purchase that still have something left to spend. */
public record OpenGrant(long id, long remainingPoints, Instant earnedAt, Instant storedExpiresAt) {}
