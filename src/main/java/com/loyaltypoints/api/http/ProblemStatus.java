package com.loyaltypoints.api.http;

import com.loyaltypoints.domain.ErrorCode;
import jakarta.servlet.http.HttpServletResponse;

/**
 * The HTTP status each error code is answered with, and the code for a failure known only by
 * its status. The codes belong to the domain; that they travel as HTTP statuses is this
 * layer's business. A code added without a status here does not compile.
 */
final class ProblemStatus {

    private ProblemStatus() {}

    static int of(ErrorCode code) {
        return switch (code) {
            case VALIDATION_FAILED, MALFORMED_REQUEST, IDEMPOTENCY_KEY_REQUIRED -> 400;
            case UNAUTHENTICATED -> 401;
            case FORBIDDEN -> 403;
            case NOT_FOUND, CUSTOMER_NOT_FOUND, REWARD_NOT_FOUND, PURCHASE_NOT_FOUND -> 404;
            case METHOD_NOT_ALLOWED -> 405;
            case NOT_ACCEPTABLE -> 406;
            case PURCHASE_CONFLICT,
                    IDEMPOTENCY_KEY_CONFLICT,
                    INSUFFICIENT_POINTS,
                    REWARD_UNAVAILABLE,
                    REFUND_CONFLICT,
                    REFUND_EXCEEDS_PURCHASE -> 409;
            case PAYLOAD_TOO_LARGE -> 413;
            case UNSUPPORTED_MEDIA_TYPE -> 415;
            case CURRENCY_NOT_SUPPORTED -> 422;
            case INTERNAL_ERROR -> 500;
            case SERVICE_UNAVAILABLE -> 503;
        };
    }

    /**
     * The code for a failure known only by its HTTP status: one raised by the web framework
     * or the servlet container rather than by a loyalty rule.
     */
    static ErrorCode codeFor(int status) {
        return switch (status) {
            case 401 -> ErrorCode.UNAUTHENTICATED;
            case 403 -> ErrorCode.FORBIDDEN;
            case 404 -> ErrorCode.NOT_FOUND;
            case 405 -> ErrorCode.METHOD_NOT_ALLOWED;
            case 406 -> ErrorCode.NOT_ACCEPTABLE;
            case 413 -> ErrorCode.PAYLOAD_TOO_LARGE;
            case 415 -> ErrorCode.UNSUPPORTED_MEDIA_TYPE;
            case 503 -> ErrorCode.SERVICE_UNAVAILABLE;
            // The server declining something the client asked for is not a server fault.
            case 501, 505 -> ErrorCode.MALFORMED_REQUEST;
            default ->
                status >= HttpServletResponse.SC_INTERNAL_SERVER_ERROR
                        ? ErrorCode.INTERNAL_ERROR
                        : ErrorCode.MALFORMED_REQUEST;
        };
    }

    /** Whether the fault is the service's own (5xx) and not the caller's. */
    static boolean isServerFault(ErrorCode code) {
        return of(code) >= HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
    }
}
