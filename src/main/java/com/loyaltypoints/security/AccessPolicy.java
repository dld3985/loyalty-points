package com.loyaltypoints.security;

/**
 * Authentication and authorization extension point. Every request under {@code /api} passes
 * through {@link #check} before it reaches a controller.
 *
 * <p>The shipped implementation permits everything, which is acceptable for local development
 * only. To secure a deployment, provide an {@code AccessPolicy} bean that verifies the caller
 * and throws {@code LoyaltyException} with {@code UNAUTHENTICATED} or {@code FORBIDDEN}.
 */
@FunctionalInterface
public interface AccessPolicy {

    void check(AccessRequest request);

    /**
     * @param method     HTTP method
     * @param route      the route template that matched, such as {@code /api/v1/customers/{customerId}/balance}.
     *                   Routes that are not per customer differ in who may use them: anyone may
     *                   read the rewards, but {@code /api/v1/customers} lists every customer
     * @param customerId the customer the route addresses, or null for routes that are not per customer
     * @param headers    read access to request headers (for a bearer token, a mutual-TLS subject, etc.)
     */
    record AccessRequest(
            String method, String route, String customerId, java.util.function.UnaryOperator<String> headers) {}
}
