package com.loyaltypoints.api.http;

import com.loyaltypoints.domain.ErrorCode;
import com.loyaltypoints.logging.LogFields;
import com.loyaltypoints.repository.DatabaseFault;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.slf4j.event.Level;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.web.servlet.HandlerMapping;

/**
 * The one place a failure is turned into what the caller sees and what the operator sees.
 *
 * <p>The caller gets an RFC 9457 problem document: a stable code, its fixed title and the
 * correlation id. The operator gets one log event per failed request on the
 * {@value #LOGGER} logger, carrying the same code and correlation id plus everything that
 * must not leave the process: the route, the internal cause, the database state and, for
 * server faults, the stack trace.
 */
final class Problems {

    static final String LOGGER = "com.loyaltypoints.problem";

    /** Request attribute holding the {@link ErrorCode} of a failed request, for the access log. */
    static final String ERROR_CODE_ATTRIBUTE = Problems.class.getName() + ".errorCode";

    /**
     * Request attribute holding a failure that an exception handler met after the response had
     * begun, and so could not answer. {@link CorrelationFilter} raises it again.
     */
    static final String FAILED_AFTER_RESPONSE_STARTED_ATTRIBUTE =
            Problems.class.getName() + ".failedAfterResponseStarted";

    private static final Logger log = LoggerFactory.getLogger(LOGGER);

    private Problems() {}

    static ProblemDetail document(ErrorCode code, String detail) {
        ProblemDetail problem =
                ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(ProblemStatus.of(code)), detail);
        problem.setType(URI.create(type(code)));
        problem.setTitle(code.title());
        problem.setProperty("code", code.name());
        String correlationId = MDC.get(CorrelationFilter.MDC_KEY);
        if (correlationId != null) {
            problem.setProperty("correlationId", correlationId);
        }
        return problem;
    }

    /**
     * The same document as text, for the servlet container's error path where no message
     * converter exists. Every value is a constant or an id already checked to be plain.
     */
    static String json(ErrorCode code, String correlationId) {
        return "{\"type\":\"" + type(code) + "\",\"title\":\"" + code.title() + "\",\"status\":"
                + ProblemStatus.of(code)
                + ",\"detail\":\"" + code.title() + "\",\"code\":\"" + code.name()
                + "\",\"correlationId\":\"" + correlationId + "\"}";
    }

    private static String type(ErrorCode code) {
        return "urn:loyalty-points:problem:"
                + code.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    /**
     * Records a request the service declined (4xx). Logged without the exception: the
     * message of a rejected request can repeat what the caller sent.
     *
     * @param cause internal reason, such as the rejecting exception's class name; may be null
     */
    static void refused(HttpServletRequest request, ErrorCode code, String cause) {
        boolean accessDenied = code == ErrorCode.UNAUTHENTICATED || code == ErrorCode.FORBIDDEN;
        event(
                        request,
                        accessDenied ? Level.WARN : Level.INFO,
                        LogFields.Events.REQUEST_REFUSED,
                        code,
                        ProblemStatus.of(code),
                        cause,
                        null)
                .log("Request refused");
    }

    /**
     * Records a request the service could not complete (5xx), with the stack trace.
     *
     * @param level ERROR when someone should be told now, WARN when the caller's retry is expected to succeed
     */
    static void failed(HttpServletRequest request, Level level, ErrorCode code, String cause, Throwable thrown) {
        event(request, level, LogFields.Events.REQUEST_FAILED, code, ProblemStatus.of(code), cause, thrown)
                .log("Request failed");
    }

    /**
     * Records a failure that came after part of the response had been sent. The caller has
     * the status that went out with that part, so that is the status recorded, not a 500.
     * A warning: the usual cause is the caller hanging up.
     */
    static void failedAfterResponseStarted(HttpServletRequest request, int statusAlreadySent, Throwable thrown) {
        event(
                        request,
                        Level.WARN,
                        LogFields.Events.REQUEST_FAILED,
                        ErrorCode.INTERNAL_ERROR,
                        statusAlreadySent,
                        LogFields.Causes.RESPONSE_ALREADY_COMMITTED,
                        thrown)
                .log("Request failed after the response had started");
    }

    private static LoggingEventBuilder event(
            HttpServletRequest request,
            Level level,
            String name,
            ErrorCode code,
            int status,
            String cause,
            Throwable thrown) {
        request.setAttribute(ERROR_CODE_ATTRIBUTE, code);
        LoggingEventBuilder event = log.atLevel(level)
                .addKeyValue(LogFields.EVENT, name)
                .addKeyValue(LogFields.ERROR_CODE, code)
                .addKeyValue(LogFields.HTTP_METHOD, request.getMethod())
                .addKeyValue(LogFields.HTTP_ROUTE, route(request))
                .addKeyValue(LogFields.HTTP_STATUS, status);
        if (cause != null) {
            event = event.addKeyValue(LogFields.ERROR_CAUSE, cause);
        }
        String sqlState = DatabaseFault.sqlState(thrown);
        if (sqlState != null) {
            event = event.addKeyValue(LogFields.DB_SQLSTATE, sqlState);
        }
        return thrown == null ? event : event.setCause(thrown);
    }

    /** The route template, never the raw path: the path carries the customer id. */
    static String route(HttpServletRequest request) {
        Object route = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        return route == null ? "unmatched" : route.toString();
    }
}
