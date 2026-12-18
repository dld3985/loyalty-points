package com.loyaltypoints.api.http;

import com.loyaltypoints.domain.ErrorCode;
import com.loyaltypoints.logging.LogFields;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.Writer;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.catalina.Container;
import org.apache.catalina.Valve;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.core.StandardHost;
import org.apache.catalina.valves.ErrorReportValve;
import org.apache.coyote.ActionCode;
import org.slf4j.MDC;
import org.slf4j.event.Level;
import org.springframework.boot.tomcat.ConfigurableTomcatWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Requests the servlet container refuses before any application code runs: an illegal
 * request target, an encoded slash or NUL in the path, oversized headers. Tomcat answers
 * those with its own HTML page and logs nothing. This replaces that page with the same
 * problem document, correlation id and response headers as every other failure, and records
 * the refusal, so a probe of the service's edge is visible to whoever watches the logs.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public class ContainerErrors implements WebServerFactoryCustomizer<ConfigurableTomcatWebServerFactory> {

    @Override
    public void customize(ConfigurableTomcatWebServerFactory factory) {
        // Registered last, so the error page the framework installs by default is already there to be replaced.
        factory.addContextCustomizers(context -> {
            Container host = context.getParent();
            for (Valve valve : host.getPipeline().getValves()) {
                if (valve instanceof ErrorReportValve) {
                    host.getPipeline().removeValve(valve);
                }
            }
            host.getPipeline().addValve(new ProblemReportValve());
            if (host instanceof StandardHost standardHost) {
                standardHost.setErrorReportValveClass(ProblemReportValve.class.getName());
            }
        });
    }

    /** Public with a public constructor because the container may instantiate it by name. */
    public static final class ProblemReportValve extends ErrorReportValve {

        @Override
        protected void report(Request request, Response response, Throwable throwable) {
            int containerStatus = response.getStatus();
            if (containerStatus < HttpServletResponse.SC_BAD_REQUEST
                    || response.getContentWritten() > 0
                    || !response.setErrorReported()) {
                return;
            }
            AtomicBoolean ioAllowed = new AtomicBoolean(false);
            response.getCoyoteResponse().action(ActionCode.IS_IO_ALLOWED, ioAllowed);
            if (!ioAllowed.get()) {
                return;
            }
            ErrorCode code = ProblemStatus.codeFor(containerStatus);
            // Normally there is no id yet: the request never reached the filter that assigns one.
            String correlationId = request.getAttribute(CorrelationFilter.ATTRIBUTE) instanceof String id
                    ? id
                    : CorrelationFilter.correlationId(null);
            MDC.put(CorrelationFilter.MDC_KEY, correlationId);
            try {
                if (request.getAttribute(Problems.ERROR_CODE_ATTRIBUTE) == null) {
                    // The request line itself is suspect and is not logged; the container's status is.
                    String cause = LogFields.Causes.CONTAINER_STATUS_PREFIX + containerStatus;
                    if (ProblemStatus.isServerFault(code)) {
                        Problems.failed(request, Level.ERROR, code, cause, throwable);
                    } else {
                        Problems.refused(request, code, cause);
                    }
                }
                response.setStatus(ProblemStatus.of(code));
                response.setContentType("application/problem+json");
                response.setCharacterEncoding("utf-8");
                response.setHeader(CorrelationFilter.HEADER, correlationId);
                CorrelationFilter.harden(response);
                Writer writer = response.getReporter();
                if (writer != null) {
                    writer.write(Problems.json(code, correlationId));
                    response.finishResponse();
                }
            } catch (IOException | IllegalStateException e) {
                // The connection is already unusable; there is nobody left to tell.
            } finally {
                MDC.remove(CorrelationFilter.MDC_KEY);
            }
        }
    }
}
