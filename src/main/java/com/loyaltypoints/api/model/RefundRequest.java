package com.loyaltypoints.api.model;

import java.math.BigDecimal;

/** Body of "refund a purchase". Schema {@code RefundRequest} in docs/openapi.yaml. */
public record RefundRequest(String refundId, BigDecimal amount, String currency) {}
