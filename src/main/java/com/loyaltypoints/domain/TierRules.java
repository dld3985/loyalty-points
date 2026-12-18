package com.loyaltypoints.domain;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Tier status from qualifying points: the points earned by purchases inside the window, net
 * of what refunds reversed. Status only; a tier does not change how points are earned.
 *
 * <p>The levels are the program's own: any number of them, by any names. Nothing here knows
 * what a tier is called. Pure logic: no clock, no database.
 */
public final class TierRules {

    private static final int MOST_LEVELS = 20;
    private static final int LONGEST_NAME = 40;

    /** One tier of a program: its name and the qualifying points it takes. */
    public record Level(String name, long minimumPoints) {}

    /**
     * Where a customer stands. {@code tier} is null below the lowest level; {@code nextTier}
     * and {@code pointsToNextTier} are null at the highest, and in a program without tiers.
     */
    public record Standing(String tier, long qualifyingPoints, String nextTier, Long pointsToNextTier) {}

    private final List<Level> levels;

    /** @param levels lowest first; may be empty, for a program that has no tiers */
    public TierRules(List<Level> levels) {
        if (levels.size() > MOST_LEVELS) {
            throw new IllegalArgumentException("loyalty.tiers.levels: at most " + MOST_LEVELS + " levels");
        }
        Set<String> names = new HashSet<>();
        long previous = -1;
        for (Level level : levels) {
            String name = level.name();
            if (name == null || name.isBlank() || name.length() > LONGEST_NAME || !name.equals(name.strip())) {
                throw new IllegalArgumentException("loyalty.tiers.levels: each level needs a name of 1 to "
                        + LONGEST_NAME + " characters with no space at either end");
            }
            if (!names.add(name.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("loyalty.tiers.levels: the name " + name + " is used twice");
            }
            if (level.minimumPoints() <= previous) {
                throw new IllegalArgumentException(
                        "loyalty.tiers.levels: minimum-points must not be negative and must increase, lowest first");
            }
            previous = level.minimumPoints();
        }
        this.levels = List.copyOf(levels);
    }

    public List<Level> levels() {
        return levels;
    }

    public Standing standing(long qualifyingPoints) {
        Level held = null;
        Level next = null;
        for (Level level : levels) {
            if (qualifyingPoints < level.minimumPoints()) {
                next = level;
                break;
            }
            held = level;
        }
        return new Standing(
                held == null ? null : held.name(),
                qualifyingPoints,
                next == null ? null : next.name(),
                next == null ? null : next.minimumPoints() - qualifyingPoints);
    }

    /** Purchases recorded strictly after this instant count towards the tier. */
    public static Instant windowStart(Instant now, ZoneId zone, int months) {
        return ZonedDateTime.ofInstant(now, zone).minusMonths(months).toInstant();
    }
}
