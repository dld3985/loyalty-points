package com.loyaltypoints.api.http;

import com.loyaltypoints.domain.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import org.apache.tomcat.util.http.InvalidParameterException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Refusals by the servlet container that surface inside the application. A query string the
 * container cannot parse, or one with too many parameters, is found out only when a
 * parameter is first read, which happens inside the framework: so it arrives as an exception
 * and not as a request the container refused ({@link ContainerErrors} answers those).
 *
 * <p>Asked before {@link ApiExceptionHandler}, which would otherwise take it for a defect.
 * With {@link ContainerErrors}, one of the two places that know which container this is.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ContainerExceptionHandler {

    @ExceptionHandler(InvalidParameterException.class)
    ResponseEntity<Object> handleUnparseableQuery(InvalidParameterException ex, HttpServletRequest request) {
        ErrorCode code = ex.getErrorCode() == ProblemStatus.of(ErrorCode.PAYLOAD_TOO_LARGE)
                ? ErrorCode.PAYLOAD_TOO_LARGE
                : ErrorCode.MALFORMED_REQUEST;
        Problems.refused(request, code, ex.getClass().getSimpleName());
        return ApiExceptionHandler.respond(Problems.document(code, code.title()));
    }
}
