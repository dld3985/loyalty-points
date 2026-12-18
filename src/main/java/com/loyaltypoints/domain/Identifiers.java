package com.loyaltypoints.domain;

import java.util.regex.Pattern;

/** Caller-supplied identifiers. Validated once, at the edge of the domain. */
public final class Identifiers {

    /** The header a redemption's idempotency key arrives in, and the name it is reported under. */
    public static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";

    /** The caller's own references: purchase ids, refund ids and idempotency keys share one form. */
    private static final String REFERENCE_FORM = "[A-Za-z0-9._:-]{1,100}";

    private static final String REFERENCE_RULE = "1-100 characters: letters, digits, '.', '_', ':' or '-'";

    private static final Pattern CUSTOMER_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    private static final Pattern PURCHASE_ID = Pattern.compile(REFERENCE_FORM);
    private static final Pattern REWARD_CODE = Pattern.compile("[a-z0-9-]{1,64}");
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile(REFERENCE_FORM);

    private Identifiers() {}

    public static String customerId(String value) {
        return require("customerId", value, CUSTOMER_ID, "1-64 characters: letters, digits, '.', '_' or '-'");
    }

    /** A customer id sent back as the place to continue a list from. */
    public static String customerIdCursor(String value) {
        return require("after", value, CUSTOMER_ID, "the nextAfter value of an earlier page");
    }

    public static String purchaseId(String value) {
        return require("purchaseId", value, PURCHASE_ID, REFERENCE_RULE);
    }

    public static String refundId(String value) {
        return require("refundId", value, PURCHASE_ID, REFERENCE_RULE);
    }

    public static String rewardCode(String value) {
        return require("rewardCode", value, REWARD_CODE, "1-64 characters: lower-case letters, digits or '-'");
    }

    public static String idempotencyKey(String value) {
        if (value == null || value.isBlank()) {
            throw new LoyaltyException(
                    ErrorCode.IDEMPOTENCY_KEY_REQUIRED,
                    "Send an " + IDEMPOTENCY_KEY_HEADER + " header so a retry cannot redeem twice");
        }
        return require(IDEMPOTENCY_KEY_HEADER, value, IDEMPOTENCY_KEY, REFERENCE_RULE);
    }

    private static String require(String field, String value, Pattern pattern, String rule) {
        if (value == null || !pattern.matcher(value).matches()) {
            throw LoyaltyException.invalid(field, "must be " + rule);
        }
        return value;
    }
}
