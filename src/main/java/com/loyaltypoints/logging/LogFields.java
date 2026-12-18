package com.loyaltypoints.logging;

/**
 * The names this service puts in its log lines: the fields it adds, the events it reports and
 * the fixed causes it gives for a failure. They are a contract with whatever reads the logs
 * (searches, dashboards, alert rules; see docs/observability.md), so each is written once,
 * here, and a build rule refuses a field name written anywhere else.
 */
public final class LogFields {

    /** What happened: one of {@link Events}. */
    public static final String EVENT = "loyalty.event";

    public static final String POINTS = "loyalty.points";
    public static final String DEBT_POINTS = "loyalty.debt_points";
    public static final String PURCHASE_ID = "loyalty.purchase_id";
    public static final String REFUND_ID = "loyalty.refund_id";
    public static final String REDEMPTION_ID = "loyalty.redemption_id";
    public static final String REWARD = "loyalty.reward";

    /** Stands in for the customer id, which is never logged. */
    public static final String CUSTOMER_REF = "loyalty.customer_ref";

    /** Joins every line one request produced with the answer its caller received. */
    public static final String CORRELATION_ID = "correlationId";

    public static final String ERROR_CODE = "loyalty.error_code";

    /** Why, for whoever operates the service: one of {@link Causes}, or the name of an exception class. */
    public static final String ERROR_CAUSE = "loyalty.error_cause";

    public static final String DB_SQLSTATE = "loyalty.db_sqlstate";

    public static final String HTTP_METHOD = "http.request.method";

    /** The route template, never the path: the path carries the customer id. */
    public static final String HTTP_ROUTE = "http.route";

    public static final String HTTP_STATUS = "http.response.status_code";
    public static final String DURATION_MS = "event.duration_ms";

    // Written once, when a process starts or a one-shot job finishes.
    public static final String CURRENCY = "loyalty.currency";
    public static final String EXPIRY_POLICY = "loyalty.expiry.policy";
    public static final String EXPIRY_POLICY_VERSION = "loyalty.expiry.policy_version";
    public static final String EXPIRY_ZONE = "loyalty.expiry.zone";
    public static final String EXPIRY_MONTH_END_RULE = "loyalty.expiry.month_end_rule";
    public static final String EXPIRY_POLICY_CHANGE_MODE = "loyalty.expiry.policy_change_mode";
    public static final String REWARDS_CONFIGURED = "loyalty.rewards_configured";
    public static final String REWARDS_RETIRED = "loyalty.rewards_retired";
    public static final String SAMPLE_CUSTOMERS = "loyalty.sample_customers";

    private LogFields() {}

    /** The values of {@link #EVENT}. */
    public static final class Events {

        public static final String PURCHASE_RECORDED = "purchase_recorded";
        public static final String PURCHASE_REPLAYED = "purchase_replayed";
        public static final String REWARD_REDEEMED = "reward_redeemed";
        public static final String REDEMPTION_REPLAYED = "redemption_replayed";
        public static final String REFUND_RECORDED = "refund_recorded";
        public static final String REFUND_REPLAYED = "refund_replayed";
        public static final String DEBT_REPAID = "debt_repaid";
        public static final String CATALOG_APPLIED = "catalog_applied";
        public static final String SAMPLE_DATA_RECORDED = "sample_data_recorded";
        public static final String REQUEST_REFUSED = "request_refused";
        public static final String REQUEST_FAILED = "request_failed";

        private Events() {}
    }

    /** The values of {@link #ERROR_CAUSE} that are fixed names. */
    public static final class Causes {

        public static final String DATABASE_BUSY = "database_busy";
        public static final String DATABASE_UNREACHABLE = "database_unreachable";
        public static final String RESPONSE_ALREADY_COMMITTED = "response_already_committed";
        public static final String ERROR_DISPATCH = "error_dispatch";

        /** The caller hung up before it could be answered. Not a fault of the service. */
        public static final String CLIENT_DISCONNECTED = "client_disconnected";

        /** Followed by the status the servlet container gave a request it refused itself. */
        public static final String CONTAINER_STATUS_PREFIX = "container_status_";

        private Causes() {}
    }
}
