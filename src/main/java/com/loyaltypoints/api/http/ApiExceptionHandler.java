package com.loyaltypoints.api.http;

import com.loyaltypoints.config.LoyaltyProperties;
import com.loyaltypoints.domain.ErrorCode;
import com.loyaltypoints.domain.LoyaltyException;
import com.loyaltypoints.logging.LogFields;
import com.loyaltypoints.repository.DatabaseFault;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Optional;
import org.slf4j.event.Level;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.util.DisconnectedClientHelper;

/**
 * Turns every failure into an RFC 9457 problem response with a stable {@code code} and the
 * request's correlation id. Internal details (SQL, class names, stack traces) never leave
 * the process; they go to the log, joined by the correlation id. See {@link Problems}.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private final String retryAfterSeconds;

    public ApiExceptionHandler(LoyaltyProperties properties) {
        this.retryAfterSeconds = String.valueOf(properties.limits().retryAfterSeconds());
    }

    @ExceptionHandler(LoyaltyException.class)
    ResponseEntity<Object> handleRefusal(
            LoyaltyException ex, HttpServletRequest request, HttpServletResponse response) {
        if (leftToTheFilter(request, response, ex)) {
            return null;
        }
        ProblemDetail problem = Problems.document(ex.code(), ex.getMessage());
        if (!ex.violations().isEmpty()) {
            problem.setProperty("violations", ex.violations());
        }
        ex.properties().forEach(problem::setProperty);
        Problems.refused(request, ex.code(), null);
        return respond(problem);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> handleUnexpected(Exception ex, HttpServletRequest request, HttpServletResponse response) {
        if (leftToTheFilter(request, response, ex)) {
            return null;
        }
        Optional<DatabaseFault> fault = DatabaseFault.of(ex);
        if (fault.isEmpty() && DisconnectedClientHelper.isClientDisconnectedException(ex)) {
            // The caller has gone. Nothing is wrong with the service and nobody is left to read a
            // problem document, so none is written. It is recorded as a warning, not as a defect.
            Problems.failed(request, Level.WARN, ErrorCode.INTERNAL_ERROR, LogFields.Causes.CLIENT_DISCONNECTED, ex);
            return ResponseEntity.status(ProblemStatus.of(ErrorCode.INTERNAL_ERROR))
                    .build();
        }
        if (fault.isEmpty()) {
            Problems.failed(
                    request,
                    Level.ERROR,
                    ErrorCode.INTERNAL_ERROR,
                    ex.getClass().getSimpleName(),
                    ex);
            return respond(Problems.document(ErrorCode.INTERNAL_ERROR, "An unexpected error occurred"));
        }
        // The caller is told only to retry; the log says which kind of trouble it was. Contention
        // is expected to pass, so it is a warning. An unreachable database is an error.
        boolean busy = fault.get() == DatabaseFault.BUSY;
        Problems.failed(
                request,
                busy ? Level.WARN : Level.ERROR,
                ErrorCode.SERVICE_UNAVAILABLE,
                busy ? LogFields.Causes.DATABASE_BUSY : LogFields.Causes.DATABASE_UNREACHABLE,
                ex);
        // The transaction has rolled back and every write is idempotent, so a retry is safe.
        return ResponseEntity.status(ProblemStatus.of(ErrorCode.SERVICE_UNAVAILABLE))
                .header(HttpHeaders.RETRY_AFTER, retryAfterSeconds)
                .body(Problems.document(ErrorCode.SERVICE_UNAVAILABLE, "Please retry shortly"));
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex, Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        ErrorCode code = ex instanceof HttpMessageNotReadableException && causedByOversizedBody(ex)
                ? ErrorCode.PAYLOAD_TOO_LARGE
                : ProblemStatus.codeFor(statusCode.value());
        HttpServletRequest servletRequest = ((ServletWebRequest) request).getRequest();
        if (leftToTheFilter(servletRequest, ((ServletWebRequest) request).getResponse(), ex)) {
            return null;
        }
        if (ProblemStatus.isServerFault(code)) {
            Problems.failed(servletRequest, Level.ERROR, code, ex.getClass().getSimpleName(), ex);
        } else {
            Problems.refused(servletRequest, code, ex.getClass().getSimpleName());
        }
        // The framework's own detail text can echo input or type names, so it is replaced.
        return super.handleExceptionInternal(
                ex,
                Problems.document(code, code.title()),
                headers,
                HttpStatusCode.valueOf(ProblemStatus.of(code)),
                request);
    }

    /**
     * True when part of the answer has already been sent. It cannot be replaced by a problem
     * document, so the failure is left to {@link CorrelationFilter}: that records it once,
     * against the status the caller received, and lets the container cut the connection
     * instead of finishing an answer that is broken.
     */
    private static boolean leftToTheFilter(HttpServletRequest request, HttpServletResponse response, Exception ex) {
        if (response == null || !response.isCommitted()) {
            return false;
        }
        request.setAttribute(Problems.FAILED_AFTER_RESPONSE_STARTED_ATTRIBUTE, ex);
        return true;
    }

    private static boolean causedByOversizedBody(Throwable thrown) {
        for (Throwable t = thrown; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof BodyTooLargeException) {
                return true;
            }
        }
        return false;
    }

    static ResponseEntity<Object> respond(ProblemDetail problem) {
        return ResponseEntity.status(problem.getStatus()).body(problem);
    }
}
