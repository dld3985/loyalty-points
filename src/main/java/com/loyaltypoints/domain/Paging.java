package com.loyaltypoints.domain;

import java.util.regex.Pattern;

/**
 * How much of a history to return, and where to start. A history is read newest first;
 * {@code before} is the cursor a previous page handed back, so a page never shifts when
 * something new is recorded while a caller is reading.
 */
public record Paging(int limit, long before) {

    public static final int DEFAULT_LIMIT = 50;
    public static final int MAX_LIMIT = 200;

    private static final Pattern WHOLE_NUMBER = Pattern.compile("[0-9]{1,18}");
    private static final long FROM_THE_NEWEST = Long.MAX_VALUE;

    /** Both values as the caller sent them; null means "not given". */
    public static Paging of(String limit, String before) {
        return new Paging(limit(limit), before == null ? FROM_THE_NEWEST : cursor(before));
    }

    public static int limit(String value) {
        if (value == null) {
            return DEFAULT_LIMIT;
        }
        // Checked as text first, so an absurdly long number is refused without being parsed.
        if (!WHOLE_NUMBER.matcher(value).matches() || Long.parseLong(value) < 1 || Long.parseLong(value) > MAX_LIMIT) {
            throw LoyaltyException.invalid("limit", "must be a whole number from 1 to " + MAX_LIMIT);
        }
        return Integer.parseInt(value);
    }

    private static long cursor(String value) {
        if (!WHOLE_NUMBER.matcher(value).matches() || Long.parseLong(value) < 1) {
            throw LoyaltyException.invalid("before", "must be the nextBefore value of an earlier page");
        }
        return Long.parseLong(value);
    }

    /** One more than asked for: the extra row, if it comes back, says there is another page. */
    public int fetchSize() {
        return limit + 1;
    }
}
