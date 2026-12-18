package com.loyaltypoints.acceptance;

import com.loyaltypoints.support.Http;
import com.loyaltypoints.support.MutableClock;
import com.loyaltypoints.support.TestApp;

/**
 * Where the acceptance tests point. By default they start the real application against a
 * PostgreSQL container. With {@code -Dloyalty.acceptance.base-url=http://host:port} they run
 * unchanged against an already-deployed stack (for example the Compose stack); tests that
 * need to move the clock are skipped in that mode.
 */
final class AcceptanceTarget {

    private static final String EXTERNAL =
            System.getProperty("loyalty.acceptance.base-url", "").trim();

    private AcceptanceTarget() {}

    static boolean external() {
        return !EXTERNAL.isEmpty();
    }

    static Http http() {
        return external() ? new Http(EXTERNAL) : TestApp.shared().http();
    }

    static MutableClock clock() {
        if (external()) {
            throw new IllegalStateException("The clock of an external deployment cannot be controlled");
        }
        return TestApp.shared().clock();
    }

    static String unique(String prefix) {
        return prefix + "-" + java.util.UUID.randomUUID().toString().substring(0, 12);
    }
}
