package com.loyaltypoints.support;

import com.loyaltypoints.LoyaltyPointsApplication;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Test harness: one real PostgreSQL container for the whole test JVM, initialised by the
 * same role script and migrated by the same "migrate" job that a deployment uses, plus the
 * real application started on a random port with a controllable clock.
 *
 * <p>All passwords here are fixed fake values that exist only inside the throwaway container.
 */
public final class TestApp implements AutoCloseable {

    public static final String SUPERUSER_PASSWORD = "test-super-pw-2b6e41";
    public static final String OWNER_PASSWORD = "test-owner-pw-7f3a90";
    public static final String APP_PASSWORD = "test-app-pw-9c1d55";
    public static final String CUSTOMER_REF_KEY = "test-customer-ref-key-4e8b17a0c2d9f6";
    public static final String RETRY_AFTER_SECONDS = "3";

    /** The example program the local stack runs: its tiers and rewards are what the tests expect. */
    public static final String PROGRAM_FILE = "deploy/program/program.yaml";

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName("loyalty")
            .withUsername("postgres")
            .withPassword(SUPERUSER_PASSWORD)
            .withEnv("LOYALTY_DB_OWNER_PASSWORD", OWNER_PASSWORD)
            .withEnv("LOYALTY_DB_APP_PASSWORD", APP_PASSWORD)
            .withCopyFileToContainer(
                    MountableFile.forHostPath(Path.of("deploy", "postgres", "init", "01-roles.sh"), 0755),
                    "/docker-entrypoint-initdb.d/01-roles.sh");

    private static TestApp shared;
    private static TestApp listingCustomers;

    static {
        POSTGRES.start();
        migrate();
    }

    private final ConfigurableApplicationContext context;
    private final MutableClock clock;
    private final Http http;

    private TestApp(ConfigurableApplicationContext context) {
        this.context = context;
        this.clock = context.getBean(MutableClock.class);
        this.http = new Http("http://127.0.0.1:" + context.getEnvironment().getProperty("local.server.port"));
    }

    /** The application with default configuration, shared by every test that does not need its own. */
    public static synchronized TestApp shared() {
        if (shared == null) {
            shared = start(Map.of());
        }
        return shared;
    }

    /** A second shared application over the same database, with the customer list switched on. */
    public static synchronized TestApp listingCustomers() {
        if (listingCustomers == null) {
            listingCustomers = start(Map.of("loyalty.demo.customer-list", "true"));
        }
        return listingCustomers;
    }

    /** Override value that removes a setting altogether, to prove a missing value is refused. */
    public static final String UNSET = "\u0000unset";

    /** A separate application instance over the same database, with configuration overrides. */
    public static TestApp start(Map<String, String> overrides, Class<?>... extraConfiguration) {
        List<Class<?>> sources = new ArrayList<>(List.of(LoyaltyPointsApplication.class, ClockConfig.class));
        sources.addAll(List.of(extraConfiguration));
        Map<String, String> settings = new java.util.LinkedHashMap<>();
        settings.put("server.port", "0");
        settings.put("loyalty.db.url", jdbcUrl());
        settings.put("loyalty.db.app-password", APP_PASSWORD);
        settings.put("loyalty.logging.customer-ref-key", CUSTOMER_REF_KEY);
        // Not the value the service ships with, so the tests show the setting is what is sent.
        settings.put("loyalty.limits.retry-after-seconds", RETRY_AFTER_SECONDS);
        settings.put("loyalty.program-file", PROGRAM_FILE);
        settings.putAll(overrides);
        List<String> args = new ArrayList<>();
        settings.forEach((key, value) -> {
            if (!UNSET.equals(value)) {
                args.add("--" + key + "=" + value);
            }
        });
        return new TestApp(
                new SpringApplicationBuilder(sources.toArray(Class<?>[]::new)).run(args.toArray(String[]::new)));
    }

    /** Applies the schema exactly as a deployment does: the application's own one-shot migrate job. */
    private static void migrate() {
        migrate(PROGRAM_FILE);
    }

    /** The migrate job again, for another program: it also brings the reward catalog into line with it. */
    public static void migrate(String programFile) {
        new SpringApplicationBuilder(LoyaltyPointsApplication.class)
                .profiles("migrate")
                .run(
                        "--loyalty.db.url=" + jdbcUrl(),
                        "--loyalty.db.owner-password=" + OWNER_PASSWORD,
                        "--loyalty.program-file=" + programFile)
                .close();
    }

    public static String jdbcUrl() {
        return POSTGRES.getJdbcUrl();
    }

    /** Schema-owner connection, for assertions and fault injection only. */
    public static JdbcClient ownerJdbc() {
        return JdbcClient.create(new DriverManagerDataSource(jdbcUrl(), "loyalty_owner", OWNER_PASSWORD));
    }

    /** Database superuser, for simulating an outage only. */
    public static JdbcClient superuserJdbc() {
        return JdbcClient.create(new DriverManagerDataSource(jdbcUrl(), "postgres", SUPERUSER_PASSWORD));
    }

    /** A connection with exactly the privileges the running service has. */
    public static JdbcClient appJdbc() {
        return JdbcClient.create(new DriverManagerDataSource(jdbcUrl(), "loyalty_app", APP_PASSWORD));
    }

    public static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 12);
    }

    public Http http() {
        return http;
    }

    public MutableClock clock() {
        return clock;
    }

    public <T> T bean(Class<T> type) {
        return context.getBean(type);
    }

    public <T> T bean(String name, Class<T> type) {
        return context.getBean(name, type);
    }

    @Override
    public void close() {
        context.close();
    }

    @Configuration(proxyBeanMethods = false)
    static class ClockConfig {
        @Bean
        MutableClock testClock() {
            return new MutableClock();
        }
    }
}
