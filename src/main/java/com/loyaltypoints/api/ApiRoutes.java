package com.loyaltypoints.api;

/** Where the API is served. Written once, so a new prefix or version is one change. */
public final class ApiRoutes {

    /** The start of every operation's path; the version is part of it. */
    public static final String BASE = "/api/v1";

    /** Everything under the API, whatever its version: what access control and request logging cover. */
    public static final String EVERYTHING = "/api/**";

    /** The path variable every route about one customer carries: {@code /customers/{customerId}/...}. */
    public static final String CUSTOMER_ID_VARIABLE = "customerId";

    private ApiRoutes() {}
}
