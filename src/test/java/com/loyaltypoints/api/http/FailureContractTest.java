package com.loyaltypoints.api.http;

import static org.assertj.core.api.Assertions.assertThat;

import com.loyaltypoints.domain.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class FailureContractTest {

    @ParameterizedTest
    @DisplayName(
            "AC-19 a failure known only by its status gets a documented code; anything unrecognised is a client or a server fault by its class")
    @CsvSource({
        "400,MALFORMED_REQUEST",
        "401,UNAUTHENTICATED",
        "403,FORBIDDEN",
        "404,NOT_FOUND",
        "405,METHOD_NOT_ALLOWED",
        "413,PAYLOAD_TOO_LARGE",
        "414,MALFORMED_REQUEST",
        "431,MALFORMED_REQUEST",
        "500,INTERNAL_ERROR",
        "501,MALFORMED_REQUEST",
        "502,INTERNAL_ERROR",
        "503,SERVICE_UNAVAILABLE",
        "505,MALFORMED_REQUEST"
    })
    void statusOnlyFailuresHaveACode(int status, ErrorCode expected) {
        assertThat(ProblemStatus.codeFor(status)).isEqualTo(expected);
    }

    @ParameterizedTest
    @DisplayName(
            "AC-19 the problem document written on the servlet container's error path is well-formed for every code")
    @EnumSource(ErrorCode.class)
    void containerProblemDocumentIsWellFormed(ErrorCode code) {
        JsonNode document = JsonMapper.builder().build().readTree(Problems.json(code, "corr-0123456789"));

        assertThat(document.path("code").asString()).isEqualTo(code.name());
        assertThat(document.path("title").asString()).isEqualTo(code.title());
        assertThat(document.path("status").asInt()).isEqualTo(ProblemStatus.of(code));
        assertThat(document.path("type").asString()).startsWith("urn:loyalty-points:problem:");
        assertThat(document.path("correlationId").asString()).isEqualTo("corr-0123456789");
    }
}
