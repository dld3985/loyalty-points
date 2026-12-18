package com.loyaltypoints.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.loyaltypoints.support.Http;
import com.loyaltypoints.support.Http.Response;
import com.loyaltypoints.support.Logs;
import com.loyaltypoints.support.TestApp;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Requests the servlet container refuses, and failures the application's own handling never sees. SEC-10.
 */
@Tag("security")
@ExtendWith(OutputCaptureExtension.class)
class FailuresOutsideTheApplicationIT {

    private static final List<String> INTERNALS = List.of(
            "Exception",
            "org.springframework",
            "com.loyaltypoints",
            "java.",
            "SQL",
            "postgres",
            "jdbc",
            "Tomcat",
            "at com.",
            "stackTrace",
            "trace");

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final TestApp app = TestApp.shared();

    private final Http api = app.http();

    @Test
    @DisplayName(
            "SEC-10 a request refused before the application runs, or a failure that escapes it, is still a problem document and is still logged once")
    void failuresOutsideTheApplicationAreAnsweredAndLogged(CapturedOutput output) {
        // Refused by the servlet container: no filter, controller or exception handler ever runs.
        List<Response> refusedByContainer = List.of(
                api.get("/api/v1/customers/a%00b/balance"),
                api.get("/api/v1/customers/%2e%2e%2f%2e%2e%2fetc%2fpasswd/balance"));
        assertThat(refusedByContainer).allSatisfy(r -> {
            assertThat(r.status()).isEqualTo(400);
            assertThat(r.header("Content-Type")).startsWith("application/problem+json");
            assertThat(r.code()).isEqualTo("MALFORMED_REQUEST");
            assertThat(r.json().path("type").asString()).isEqualTo("urn:loyalty-points:problem:malformed-request");
            assertThat(r.json().path("correlationId").asString()).isNotBlank().isEqualTo(r.header("X-Correlation-Id"));
        });

        try (TestApp faulty = TestApp.start(Map.of(), FaultInjection.class)) {
            Http http = faulty.http();
            String thrownId = TestApp.unique("corr");
            String sentId = TestApp.unique("corr");

            Response thrown = http.get("/api/v1/rewards", "X-Test-Fault", "throw", "X-Correlation-Id", thrownId);
            Response sent = http.get("/api/v1/rewards", "X-Test-Fault", "send-error", "X-Correlation-Id", sentId);

            assertThat(thrown.status()).isEqualTo(500);
            assertThat(thrown.code()).isEqualTo("INTERNAL_ERROR");
            assertThat(thrown.json().path("correlationId").asString()).isEqualTo(thrownId);
            assertThat(thrown.body()).doesNotContain(INTERNALS).doesNotContain("internal-detail-77");
            assertThat(sent.status()).isEqualTo(503);
            assertThat(sent.header("Content-Type")).startsWith("application/problem+json");
            assertThat(sent.code()).isEqualTo("SERVICE_UNAVAILABLE");
            assertThat(sent.json().path("correlationId").asString()).isEqualTo(sentId);

            await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                for (Response r : refusedByContainer) {
                    JsonNode refusal =
                            Logs.only(Logs.ofRequest(output.getAll(), r.header("X-Correlation-Id")), "request_refused");
                    assertThat(refusal.path("loyalty").path("error_code").asString())
                            .isEqualTo("MALFORMED_REQUEST");
                    assertThat(refusal.path("loyalty").path("error_cause").asString())
                            .isEqualTo("container_status_400");
                    assertThat(refusal.path("http").path("route").asString()).isEqualTo("unmatched");
                }
                // The detail kept from the caller is in the log, under the caller's correlation id.
                List<JsonNode> thrownEvents = Logs.ofRequest(output.getAll(), thrownId);
                JsonNode failure = Logs.only(thrownEvents, "request_failed");
                assertThat(failure.path("log").path("level").asString()).isEqualTo("ERROR");
                assertThat(failure.path("loyalty").path("error_code").asString())
                        .isEqualTo("INTERNAL_ERROR");
                assertThat(failure.path("loyalty").path("error_cause").asString())
                        .isEqualTo("IllegalStateException");
                assertThat(failure.path("error").path("stack_trace").asString()).contains("internal-detail-77");
                JsonNode access = Logs.access(thrownEvents);
                assertThat(access.path("http")
                                .path("response")
                                .path("status_code")
                                .asInt())
                        .isEqualTo(500);
                assertThat(access.path("loyalty").path("error_code").asString()).isEqualTo("INTERNAL_ERROR");

                List<JsonNode> sentEvents = Logs.ofRequest(output.getAll(), sentId);
                JsonNode dispatched = Logs.only(sentEvents, "request_failed");
                assertThat(dispatched.path("loyalty").path("error_code").asString())
                        .isEqualTo("SERVICE_UNAVAILABLE");
                assertThat(dispatched.path("loyalty").path("error_cause").asString())
                        .isEqualTo("error_dispatch");
                assertThat(Logs.access(sentEvents)
                                .path("http")
                                .path("response")
                                .path("status_code")
                                .asInt())
                        .isEqualTo(503);
            });
        }
    }

    @Test
    @DisplayName(
            "SEC-10 a failure after part of the response has been sent cuts the response short rather than passing it off as complete, and is logged against the status already sent")
    void failureAfterTheResponseHasStarted(CapturedOutput output) {
        try (TestApp faulty = TestApp.start(Map.of(), FaultInjection.class)) {
            String correlationId = TestApp.unique("corr");

            // Over a plain socket, to see exactly what reaches the caller.
            String answer = faulty.http()
                    .raw("GET /api/v1/rewards HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n"
                            + "X-Test-Fault: throw-after-commit\r\nX-Correlation-Id: " + correlationId + "\r\n\r\n");

            // The status line and the first part had already gone; nothing can take them back.
            assertThat(answer).startsWith("HTTP/1.1 200").contains("partial-answer");
            // The body is never finished, so no client can take it for a whole answer.
            assertThat(answer).doesNotEndWith("0\r\n\r\n");
            // And nothing is tacked on: no problem document after the fact, no internal detail.
            assertThat(answer).endsWith("partial-answer\r\n").doesNotContain("internal-detail-88");

            await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                List<JsonNode> events = Logs.ofRequest(output.getAll(), correlationId);
                JsonNode failure = Logs.only(events, "request_failed");
                assertThat(failure.path("log").path("level").asString()).isEqualTo("WARN");
                assertThat(failure.path("loyalty").path("error_code").asString())
                        .isEqualTo("INTERNAL_ERROR");
                assertThat(failure.path("loyalty").path("error_cause").asString())
                        .isEqualTo("response_already_committed");
                assertThat(failure.path("error").path("stack_trace").asString()).contains("internal-detail-88");
                // Both lines record the status the caller actually received.
                assertThat(failure.path("http")
                                .path("response")
                                .path("status_code")
                                .asInt())
                        .isEqualTo(200);
                JsonNode access = Logs.access(events);
                assertThat(access.path("http")
                                .path("response")
                                .path("status_code")
                                .asInt())
                        .isEqualTo(200);
                assertThat(access.path("loyalty").path("error_code").asString()).isEqualTo("INTERNAL_ERROR");
            });
        }
    }

    @Test
    @DisplayName(
            "SEC-10 a failure inside a controller after it has begun the answer is treated like any other failure after the response has started")
    void failureInsideAControllerAfterTheResponseHasStarted(CapturedOutput output) {
        try (TestApp faulty = TestApp.start(Map.of(), FaultInjection.class)) {
            String correlationId = TestApp.unique("corr");

            String answer = faulty.http()
                    .raw("GET /api/v1/test-fault/after-commit HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n"
                            + "X-Correlation-Id: " + correlationId + "\r\n\r\n");

            assertThat(answer).startsWith("HTTP/1.1 200").contains("partial-answer");
            assertThat(answer).doesNotEndWith("0\r\n\r\n");
            assertThat(answer).endsWith("partial-answer\r\n").doesNotContain("internal-detail-99", "INTERNAL_ERROR");

            await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                List<JsonNode> events = Logs.ofRequest(output.getAll(), correlationId);
                JsonNode failure = Logs.only(events, "request_failed");
                assertThat(failure.path("log").path("level").asString()).isEqualTo("WARN");
                assertThat(failure.path("loyalty").path("error_cause").asString())
                        .isEqualTo("response_already_committed");
                assertThat(failure.path("http")
                                .path("response")
                                .path("status_code")
                                .asInt())
                        .isEqualTo(200);
                assertThat(Logs.access(events)
                                .path("http")
                                .path("response")
                                .path("status_code")
                                .asInt())
                        .isEqualTo(200);
            });
        }
    }

    @Test
    @DisplayName(
            "SEC-10 a caller who hangs up before the answer is not a server fault: it is recorded once, as a warning, and nothing is reported as an error")
    void aCallerWhoHangsUpIsNotAServerFault(CapturedOutput output) {
        try (TestApp faulty = TestApp.start(Map.of(), FaultInjection.class)) {
            String correlationId = TestApp.unique("corr");

            faulty.http()
                    .raw("GET /api/v1/test-fault/caller-gone HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n"
                            + "X-Correlation-Id: " + correlationId + "\r\n\r\n");

            await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                List<JsonNode> events = Logs.ofRequest(output.getAll(), correlationId);
                Logs.access(events);
                assertThat(events)
                        .extracting(event -> event.path("log").path("level").asString())
                        .doesNotContain("ERROR");
                JsonNode failure = Logs.only(events, "request_failed");
                assertThat(failure.path("log").path("level").asString()).isEqualTo("WARN");
                assertThat(failure.path("loyalty").path("error_cause").asString())
                        .isEqualTo("client_disconnected");
            });
        }
    }

    @Test
    @DisplayName(
            "SEC-10 a request line or headers the server will not accept are refused with a problem document, and the refusal is logged")
    void requestsNoClientWouldSendAreRefused(CapturedOutput output) {
        // Sent over a plain socket: an HTTP client declines to send any of these.
        String close = " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n";
        Map<String, String> answers = new LinkedHashMap<>();
        answers.put(
                "headers over the size limit",
                api.raw("GET /api/v1/rewards HTTP/1.1\r\nHost: localhost\r\nX-Padding: " + "a".repeat(9_000)
                        + "\r\n\r\n"));
        answers.put("an illegal character in the path", api.raw("GET /api/v1/customers/a[b/balance" + close));
        answers.put("a backslash in the path", api.raw("GET /api/v1/customers/a\\b/balance" + close));

        List<String> correlationIds = new ArrayList<>();
        answers.forEach((what, answer) -> {
            assertThat(answer).as(what).startsWith("HTTP/1.1 400");
            assertThat(answer)
                    .as(what)
                    .containsIgnoringCase("content-type: application/problem+json")
                    .containsIgnoringCase("x-content-type-options: nosniff")
                    .doesNotContain("<html", "Tomcat");
            JsonNode problem = JSON.readTree(answer.substring(answer.indexOf('{'), answer.lastIndexOf('}') + 1));
            assertThat(problem.path("code").asString()).as(what).isEqualTo("MALFORMED_REQUEST");
            String correlationId = problem.path("correlationId").asString();
            assertThat(answer).as(what).containsIgnoringCase("x-correlation-id: " + correlationId);
            correlationIds.add(correlationId);
        });
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            for (String correlationId : correlationIds) {
                JsonNode refusal = Logs.only(Logs.ofRequest(output.getAll(), correlationId), "request_refused");
                assertThat(refusal.path("loyalty").path("error_cause").asString())
                        .isEqualTo("container_status_400");
            }
        });
    }

    /** Test-only faults: in a servlet filter, outside Spring MVC and its exception handling, and in a controller. */
    @Configuration(proxyBeanMethods = false)
    static class FaultInjection {
        @Bean
        FaultyController faultyController() {
            return new FaultyController();
        }

        @Bean
        Filter faultInjectingFilter() {
            return (request, response, chain) -> {
                String fault = ((HttpServletRequest) request).getHeader("X-Test-Fault");
                if ("throw".equals(fault)) {
                    throw new IllegalStateException("fault injected, internal-detail-77");
                }
                if ("send-error".equals(fault)) {
                    ((HttpServletResponse) response).sendError(503);
                    return;
                }
                if ("throw-after-commit".equals(fault)) {
                    response.getWriter().write("partial-answer");
                    response.flushBuffer();
                    throw new IllegalStateException("fault injected after the response started, internal-detail-88");
                }
                chain.doFilter(request, response);
            };
        }
    }

    /** Test-only operations that fail inside Spring MVC. */
    @RestController
    static class FaultyController {
        @GetMapping("/api/v1/test-fault/after-commit")
        void failAfterBeginningTheAnswer(HttpServletResponse response) throws IOException {
            response.getWriter().write("partial-answer");
            response.flushBuffer();
            throw new IllegalStateException(
                    "fault injected in a controller after the response started, internal-detail-99");
        }

        /** What writing to a caller who has gone looks like to the application. */
        @GetMapping("/api/v1/test-fault/caller-gone")
        void callerHasGone() throws IOException {
            throw new IOException("Broken pipe");
        }
    }
}
