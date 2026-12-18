package com.loyaltypoints.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;

/**
 * Computes the instant at which points stop being redeemable. The result is an exclusive
 * bound: points are redeemable while {@code now < expiresAt}.
 */
public final class ExpiryCalculator {

    private final ZoneId zone;
    private final MonthEndRule monthEndRule;

    public ExpiryCalculator(ZoneId zone, MonthEndRule monthEndRule) {
        this.zone = zone;
        this.monthEndRule = monthEndRule;
    }

    public ZoneId zone() {
        return zone;
    }

    public MonthEndRule monthEndRule() {
        return monthEndRule;
    }

    public Instant expiresAt(ExpiryPolicy policy, Instant earnedAt) {
        if (policy.unit() == ExpiryPolicy.PeriodUnit.DAYS && policy.boundary() == ExpiryPolicy.Boundary.INSTANT) {
            return earnedAt.plus(policy.amount(), ChronoUnit.DAYS);
        }
        LocalDateTime earnedLocal = earnedAt.atZone(zone).toLocalDateTime();
        LocalDate targetDate = policy.unit() == ExpiryPolicy.PeriodUnit.DAYS
                ? earnedLocal.toLocalDate().plusDays(policy.amount())
                : plusMonths(earnedLocal.toLocalDate(), policy.amount());
        if (policy.boundary() == ExpiryPolicy.Boundary.END_OF_DAY) {
            return targetDate.plusDays(1).atStartOfDay(zone).toInstant();
        }
        return ZonedDateTime.of(targetDate, earnedLocal.toLocalTime(), zone).toInstant();
    }

    private LocalDate plusMonths(LocalDate date, int months) {
        LocalDate shifted = date.plusMonths(months);
        boolean clamped = shifted.getDayOfMonth() < date.getDayOfMonth();
        return clamped && monthEndRule == MonthEndRule.ROLL_FORWARD ? shifted.plusDays(1) : shifted;
    }
}
