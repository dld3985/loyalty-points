package com.loyaltypoints.domain;

/**
 * Every way a request can be declined or fail, by a stable name callers can rely on. How a
 * code is carried to the caller (its HTTP status, for one) is decided where it is carried.
 */
public enum ErrorCode {
    VALIDATION_FAILED("Request validation failed"),
    MALFORMED_REQUEST("Malformed request"),
    IDEMPOTENCY_KEY_REQUIRED("Idempotency-Key header is required"),
    UNAUTHENTICATED("Authentication required"),
    FORBIDDEN("Access denied"),
    NOT_FOUND("Resource not found"),
    CUSTOMER_NOT_FOUND("Customer not found"),
    REWARD_NOT_FOUND("Reward not found"),
    PURCHASE_NOT_FOUND("Purchase not found"),
    METHOD_NOT_ALLOWED("Method not allowed"),
    NOT_ACCEPTABLE("Not acceptable"),
    PURCHASE_CONFLICT("Purchase already recorded with different content"),
    IDEMPOTENCY_KEY_CONFLICT("Idempotency key already used with a different request"),
    INSUFFICIENT_POINTS("Insufficient available points"),
    REWARD_UNAVAILABLE("Reward is not currently available"),
    REFUND_CONFLICT("Refund already recorded with different content"),
    REFUND_EXCEEDS_PURCHASE("Refund exceeds what is left of the purchase"),
    PAYLOAD_TOO_LARGE("Request body too large"),
    UNSUPPORTED_MEDIA_TYPE("Unsupported media type"),
    CURRENCY_NOT_SUPPORTED("Currency not supported by this deployment"),
    INTERNAL_ERROR("Internal error"),
    SERVICE_UNAVAILABLE("Service temporarily unavailable");

    private final String title;

    ErrorCode(String title) {
        this.title = title;
    }

    /** The code in a few words, the same every time it is reported. */
    public String title() {
        return title;
    }
}
