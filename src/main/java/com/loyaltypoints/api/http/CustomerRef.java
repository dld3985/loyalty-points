package com.loyaltypoints.api.http;

import com.loyaltypoints.config.RequiredSettings;
import com.loyaltypoints.logging.LogFields;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The name a customer goes by in the logs: a keyed hash of the customer id. Every event for
 * one customer carries the same reference, so activity can be followed, counted and alerted
 * on, while the id itself never reaches a log. Someone holding the key can compute the
 * reference for a customer they already know; nobody can turn a reference back into an id.
 *
 * <p>HMAC-SHA-256, first 12 bytes, lower-case hex. Changing the key changes every reference.
 */
public final class CustomerRef {

    /** Logging context key; appears in the structured log as {@code loyalty.customer_ref}. */
    public static final String MDC_KEY = LogFields.CUSTOMER_REF;

    public static final String KEY_PROPERTY = RequiredSettings.CUSTOMER_REF_KEY;

    private static final String ALGORITHM = "HmacSHA256";
    private static final int MIN_KEY_LENGTH = 32;
    private static final int REF_BYTES = 12;

    private final SecretKeySpec key;

    public CustomerRef(String key) {
        if (key == null || key.length() < MIN_KEY_LENGTH) {
            // Names the setting, never the value.
            throw new IllegalArgumentException(KEY_PROPERTY + " must be at least " + MIN_KEY_LENGTH + " characters");
        }
        this.key = new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), ALGORITHM);
    }

    public String of(String customerId) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(customerId.getBytes(StandardCharsets.UTF_8)), 0, REF_BYTES);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA-256 is unavailable", e);
        }
    }
}
