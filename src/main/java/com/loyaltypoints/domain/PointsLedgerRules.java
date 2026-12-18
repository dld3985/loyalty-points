package com.loyaltypoints.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Decides which points are available at an instant and which grants a redemption consumes.
 * Pure logic: no clock, no database.
 */
public final class PointsLedgerRules {

    public record UsableGrant(long id, long remainingPoints, Instant earnedAt, Instant expiresAt) {}

    public record Allocation(long grantId, long points, Instant expiresAt) {}

    private static final Comparator<UsableGrant> EARLIEST_EXPIRY_FIRST = Comparator.comparing(UsableGrant::expiresAt)
            .thenComparing(UsableGrant::earnedAt)
            .thenComparingLong(UsableGrant::id);

    private final ExpiryCalculator calculator;
    private final ExpiryPolicy currentPolicy;
    private final PolicyChangeMode mode;

    public PointsLedgerRules(ExpiryCalculator calculator, ExpiryPolicy currentPolicy, PolicyChangeMode mode) {
        this.calculator = calculator;
        this.currentPolicy = currentPolicy;
        this.mode = mode;
    }

    public ExpiryPolicy currentPolicy() {
        return currentPolicy;
    }

    public ExpiryCalculator calculator() {
        return calculator;
    }

    public PolicyChangeMode mode() {
        return mode;
    }

    public Instant expiryForNewGrant(Instant earnedAt) {
        return calculator.expiresAt(currentPolicy, earnedAt);
    }

    public Instant effectiveExpiry(OpenGrant grant) {
        return mode == PolicyChangeMode.RETROACTIVE
                ? calculator.expiresAt(currentPolicy, grant.earnedAt())
                : grant.storedExpiresAt();
    }

    /** Unexpired grants with points left, ordered closest-to-expiry first. */
    public List<UsableGrant> usableAt(List<OpenGrant> grants, Instant now) {
        List<UsableGrant> usable = new ArrayList<>();
        for (OpenGrant grant : grants) {
            Instant expiresAt = effectiveExpiry(grant);
            if (grant.remainingPoints() > 0 && now.isBefore(expiresAt)) {
                usable.add(new UsableGrant(grant.id(), grant.remainingPoints(), grant.earnedAt(), expiresAt));
            }
        }
        usable.sort(EARLIEST_EXPIRY_FIRST);
        return usable;
    }

    public static long total(List<UsableGrant> usable) {
        long total = 0;
        for (UsableGrant grant : usable) {
            total = Math.addExact(total, grant.remainingPoints());
        }
        return total;
    }

    /** Consumes points closest to expiry first; refuses rather than overspend. */
    public static List<Allocation> allocate(List<UsableGrant> usable, long cost) {
        if (cost <= 0) {
            throw new IllegalArgumentException("cost must be positive");
        }
        long available = total(usable);
        if (available < cost) {
            throw new LoyaltyException(
                    ErrorCode.INSUFFICIENT_POINTS,
                    "This reward costs " + cost + " points; " + available + " are available",
                    Map.of("availablePoints", available, "requiredPoints", cost));
        }
        return take(usable, cost);
    }

    /** Takes up to {@code wanted} points, closest to expiry first; fewer if that is all there is. */
    public static List<Allocation> take(List<UsableGrant> usable, long wanted) {
        List<Allocation> allocations = new ArrayList<>();
        long outstanding = wanted;
        for (UsableGrant grant : usable) {
            if (outstanding == 0) {
                break;
            }
            long take = Math.min(grant.remainingPoints(), outstanding);
            allocations.add(new Allocation(grant.id(), take, grant.expiresAt()));
            outstanding -= take;
        }
        return allocations;
    }
}
