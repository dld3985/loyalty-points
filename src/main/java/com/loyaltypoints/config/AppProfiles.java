package com.loyaltypoints.config;

/**
 * The Spring profiles that turn the one image into one of its one-shot jobs. With neither, the
 * process is the service that answers requests. The same names select application-migrate.yaml
 * and application-seed.yaml, and are what compose.yaml passes on the command line.
 */
public final class AppProfiles {

    /** Applies the schema migrations and the reward catalog as the schema owner, then exits. */
    public static final String MIGRATE = "migrate";

    /** Records the sample customers through the service's own operations, then exits. */
    public static final String SEED = "seed";

    private AppProfiles() {}
}
