package com.loyaltypoints.api.http;

import com.loyaltypoints.domain.ErrorCode;
import com.loyaltypoints.logging.LogFields;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.slf4j.event.Level;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * First filter on every request: assigns the correlation id, sets response security headers,
 * writes one access-log line, and is the last line of defence for a failure nothing below
 * it handled. The log records the route template, never the raw path, so customer
 * identifiers stay out of the logs.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Correlation-Id";
    public static final String MDC_KEY = LogFields.CORRELATION_ID;

    /** Carries the id into the container's error dispatch, which runs after the MDC is cleared. */
    static final String ATTRIBUTE = CorrelationFilter.class.getName() + ".correlationId";

    private static final Logger log = LoggerFactory.getLogger("com.loyaltypoints.access");
    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9._-]{8,64}");

    private final ObjectProvider<HandlerExceptionResolver> resolver;

    public CorrelationFilter(
            @Qualifier(DispatcherServlet.HANDLER_EXCEPTION_RESOLVER_BEAN_NAME)
                    ObjectProvider<HandlerExceptionResolver> resolver) {
        this.resolver = resolver;
    }

    /** A caller's id is kept only if it is plain enough to be written to a header and a log unescaped. */
    static String correlationId(String supplied) {
        return supplied != null && SAFE_ID.matcher(supplied).matches()
                ? supplied
                : UUID.randomUUID().toString();
    }

    static void harden(HttpServletResponse response) {
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("Cross-Origin-Resource-Policy", "same-origin");
        response.setHeader("Cache-Control", "no-store");
    }

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getDispatcherType() != DispatcherType.REQUEST
                && request.getAttribute(ATTRIBUTE) instanceof String id) {
            // The container is rendering an error for a request that already has its id and access
            // line: by an error dispatch, or by an include when part of the response has already gone.
            MDC.put(MDC_KEY, id);
            try {
                chain.doFilter(request, response);
            } finally {
                MDC.remove(MDC_KEY);
            }
            return;
        }
        String correlationId = correlationId(request.getHeader(HEADER));
        MDC.put(MDC_KEY, correlationId);
        request.setAttribute(ATTRIBUTE, correlationId);
        response.setHeader(HEADER, correlationId);
        harden(response);
        long started = System.nanoTime();
        boolean unanswered = false;
        try {
            chain.doFilter(request, response);
            if (request.getAttribute(Problems.FAILED_AFTER_RESPONSE_STARTED_ATTRIBUTE) instanceof Exception late) {
                // An exception handler found the response already begun and could not answer.
                // Raised again here, the failure is recorded below like one from a filter.
                throw new ServletException(late);
            }
        } catch (IOException | ServletException | RuntimeException ex) {
            if (!answered(request, response, ex)) {
                // If part of the response has gone, its status has gone with it and is what gets logged.
                unanswered = !response.isCommitted();
                throw ex;
            }
        } finally {
            LoggingEventBuilder line = log.atInfo()
                    .addKeyValue(LogFields.HTTP_METHOD, request.getMethod())
                    .addKeyValue(LogFields.HTTP_ROUTE, Problems.route(request))
                    // Left unanswered, the container turns the failure into a 500 after this filter returns.
                    .addKeyValue(
                            LogFields.HTTP_STATUS,
                            unanswered ? HttpServletResponse.SC_INTERNAL_SERVER_ERROR : response.getStatus())
                    .addKeyValue(LogFields.DURATION_MS, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            if (request.getAttribute(Problems.ERROR_CODE_ATTRIBUTE) != null) {
                line = line.addKeyValue(LogFields.ERROR_CODE, request.getAttribute(Problems.ERROR_CODE_ATTRIBUTE));
            }
            line.log("request completed");
            MDC.remove(CustomerRef.MDC_KEY);
            MDC.remove(MDC_KEY);
        }
    }

    /**
     * A failure that escaped Spring MVC (a filter, or the response being written) is given to
     * the same exception handling as any other, so the caller still gets a problem document
     * and the failure is logged once, with this request's correlation id.
     */
    private boolean answered(HttpServletRequest request, HttpServletResponse response, Exception ex) {
        Exception cause = ex instanceof ServletException && ex.getCause() instanceof Exception inner ? inner : ex;
        if (response.isCommitted()) {
            // Part of the response has already gone, usually because the caller hung up; it cannot be replaced.
            Problems.failedAfterResponseStarted(request, response.getStatus(), cause);
            return false;
        }
        response.resetBuffer();
        if (resolver.getObject().resolveException(request, response, null, cause) != null) {
            return true;
        }
        Problems.failed(
                request, Level.ERROR, ErrorCode.INTERNAL_ERROR, cause.getClass().getSimpleName(), cause);
        return false;
    }
}
