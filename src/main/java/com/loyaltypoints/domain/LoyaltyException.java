package com.loyaltypoints.domain;

import java.util.List;
import java.util.Map;

/** A refused request. Carries only information that is safe to return to the caller. */
public class LoyaltyException extends RuntimeException {

    public record FieldViolation(String field, String message) {}

    private final ErrorCode code;
    private final List<FieldViolation> violations;
    private final Map<String, Object> properties;

    public LoyaltyException(ErrorCode code, String detail) {
        this(code, detail, List.of(), Map.of());
    }

    public LoyaltyException(ErrorCode code, String detail, Map<String, Object> properties) {
        this(code, detail, List.of(), properties);
    }

    private LoyaltyException(
            ErrorCode code, String detail, List<FieldViolation> violations, Map<String, Object> properties) {
        super(detail);
        this.code = code;
        this.violations = List.copyOf(violations);
        this.properties = Map.copyOf(properties);
    }

    public static LoyaltyException customerNotFound(String customerId) {
        return new LoyaltyException(ErrorCode.CUSTOMER_NOT_FOUND, "No customer with id " + customerId);
    }

    public static LoyaltyException invalid(String field, String message) {
        return invalid(List.of(new FieldViolation(field, message)));
    }

    public static LoyaltyException invalid(List<FieldViolation> violations) {
        return new LoyaltyException(
                ErrorCode.VALIDATION_FAILED, "One or more fields are invalid", violations, Map.of());
    }

    public ErrorCode code() {
        return code;
    }

    public List<FieldViolation> violations() {
        return violations;
    }

    public Map<String, Object> properties() {
        return properties;
    }
}
