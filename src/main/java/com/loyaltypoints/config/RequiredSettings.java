package com.loyaltypoints.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Profiles;

/**
 * Runs before anything connects to the database: stops startup with a message that names
 * each missing required setting, instead of a connection failure minutes into a rollout.
 * Values are checked for presence only and are never printed.
 *
 * <p>Each process is asked only for what it uses. The migration job needs the schema owner's
 * password. The sample-data job and the service need the application role's. Only a process
 * that answers requests writes the customer reference to its log, so only it needs the key.
 */
public class RequiredSettings implements EnvironmentPostProcessor, Ordered {

    public static final String DB_URL = "loyalty.db.url";
    public static final String DB_OWNER_PASSWORD = "loyalty.db.owner-password";
    public static final String DB_APP_PASSWORD = "loyalty.db.app-password";
    public static final String CUSTOMER_REF_KEY = "loyalty.logging.customer-ref-key";

    private static final String WEB_APPLICATION_TYPE = "spring.main.web-application-type";
    private static final String NOT_A_WEB_APPLICATION = "none";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        boolean migrate = environment.acceptsProfiles(Profiles.of(AppProfiles.MIGRATE));
        boolean answersRequests =
                !NOT_A_WEB_APPLICATION.equalsIgnoreCase(environment.getProperty(WEB_APPLICATION_TYPE));
        List<String> missing = new ArrayList<>();
        requireSetting(environment, DB_URL, missing);
        requireSetting(environment, migrate ? DB_OWNER_PASSWORD : DB_APP_PASSWORD, missing);
        if (answersRequests) {
            requireSetting(environment, CUSTOMER_REF_KEY, missing);
        }
        if (!missing.isEmpty()) {
            throw new IllegalStateException("Missing required configuration: " + String.join("; ", missing)
                    + ". Provide each as an environment variable or as a file of the dotted name in the"
                    + " secrets directory (LOYALTY_SECRETS_DIR, default /run/secrets).");
        }
    }

    private static void requireSetting(ConfigurableEnvironment environment, String property, List<String> missing) {
        String value = environment.getProperty(property);
        if (value == null || value.isBlank()) {
            missing.add(property + " (" + environmentVariable(property) + ")");
        }
    }

    /** The same setting as an environment variable: capitals, with '_' in place of '.' and '-'. */
    static String environmentVariable(String property) {
        return property.toUpperCase(Locale.ROOT).replace('.', '_').replace('-', '_');
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
