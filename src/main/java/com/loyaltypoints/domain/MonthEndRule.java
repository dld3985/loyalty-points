package com.loyaltypoints.domain;

/** What to do when adding months lands on a day that does not exist (29 Feb + 12 months). */
public enum MonthEndRule {
    /** Use the last valid day of the month: 29 Feb 2028 -> 28 Feb 2029. Never exceeds the period. */
    CLAMP,
    /** Use the first day of the next month: 29 Feb 2028 -> 1 Mar 2029. */
    ROLL_FORWARD
}
