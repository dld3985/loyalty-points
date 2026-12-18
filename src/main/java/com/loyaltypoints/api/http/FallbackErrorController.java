package com.loyaltypoints.api.http;

import com.loyaltypoints.domain.ErrorCode;
import com.loyaltypoints.logging.LogFields;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.event.Level;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Last-resort error page for failures raised outside Spring MVC (for example by the servlet
 * container). Replaces the framework's default error body so that these responses are
 * problem documents too. Requested directly, it is simply a 404. Reached after a response
 * has already started, it adds nothing.
 */
@RestController
public class FallbackErrorController implements ErrorController {

    @RequestMapping("${server.error.path:/error}")
    ResponseEntity<ProblemDetail> error(HttpServletRequest request, HttpServletResponse response) {
        Object status = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        ErrorCode code = status instanceof Integer value ? ProblemStatus.codeFor(value) : ErrorCode.NOT_FOUND;
        // Whoever raised the failure may have logged it already; it is recorded once.
        if (request.getAttribute(Problems.ERROR_CODE_ATTRIBUTE) == null) {
            if (ProblemStatus.isServerFault(code)) {
                Problems.failed(request, Level.ERROR, code, LogFields.Causes.ERROR_DISPATCH, (Throwable)
                        request.getAttribute(RequestDispatcher.ERROR_EXCEPTION));
            } else {
                Problems.refused(request, code, status instanceof Integer ? LogFields.Causes.ERROR_DISPATCH : null);
            }
        }
        if (response.isCommitted()) {
            // Part of another answer has already been sent, and the container is about to cut the
            // connection. A problem document tacked onto the end would make a broken answer look whole.
            return null;
        }
        return ResponseEntity.status(ProblemStatus.of(code)).body(Problems.document(code, code.title()));
    }
}
