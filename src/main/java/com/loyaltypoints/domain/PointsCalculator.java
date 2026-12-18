package com.loyaltypoints.domain;

/**
 * Earn rule: whole points per whole currency unit, rounded down per purchase.
 * The rule identifier is stored with every purchase so the rounding can be audited later.
 */
public final class PointsCalculator {

    private final long minorUnitsPerUnit;
    private final long pointsPerUnit;
    private final String ruleId;

    public PointsCalculator(CurrencyPolicy currency, long pointsPerUnit) {
        if (pointsPerUnit <= 0) {
            throw new IllegalArgumentException("loyalty.earn.points-per-unit must be positive");
        }
        this.minorUnitsPerUnit = currency.minorUnitsPerUnit();
        this.pointsPerUnit = pointsPerUnit;
        this.ruleId = "FLOOR_PER_PURCHASE/" + pointsPerUnit + "-per-" + currency.code() + "/v1";
    }

    public long pointsFor(long amountMinor) {
        if (amountMinor < 0) {
            throw new IllegalArgumentException("amountMinor must not be negative");
        }
        return Math.multiplyExact(amountMinor / minorUnitsPerUnit, pointsPerUnit);
    }

    public String ruleId() {
        return ruleId;
    }
}
