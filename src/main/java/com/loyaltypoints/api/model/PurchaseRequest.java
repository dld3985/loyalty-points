package com.loyaltypoints.api.model;

import java.math.BigDecimal;
import java.time.Instant;

/** Body of "record a purchase". Schema {@code PurchaseRequest} in docs/openapi.yaml. */
public record PurchaseRequest(String purchaseId, BigDecimal amount, String currency, Instant occurredAt) {}
