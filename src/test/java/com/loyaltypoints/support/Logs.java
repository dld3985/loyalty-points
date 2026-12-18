package com.loyaltypoints.support;

import java.util.List;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the application's captured console output as the structured events an operator's
 * tooling would receive. Parsing is strict: a line with a repeated key is rejected, because
 * a log pipeline that keeps only one of the two would silently drop data.
 */
public final class Logs {

    private static final JsonMapper STRICT = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();

    private Logs() {}

    public static List<JsonNode> events(CharSequence captured) {
        return captured.toString()
                .lines()
                .filter(line -> line.startsWith("{"))
                .map(STRICT::readTree)
                .toList();
    }

    /** Every event one request produced, in order. */
    public static List<JsonNode> ofRequest(CharSequence captured, String correlationId) {
        return events(captured).stream()
                .filter(event ->
                        correlationId.equals(event.path("correlationId").asString(null)))
                .toList();
    }

    /** The single event of the given kind, such as {@code request_refused}, among those given. */
    public static JsonNode only(List<JsonNode> events, String loyaltyEvent) {
        List<JsonNode> matching = events.stream()
                .filter(event ->
                        loyaltyEvent.equals(event.path("loyalty").path("event").asString(null)))
                .toList();
        if (matching.size() != 1) {
            throw new AssertionError(
                    "expected one " + loyaltyEvent + " event, found " + matching.size() + " in " + events);
        }
        return matching.get(0);
    }

    /** The access-log line among those given. */
    public static JsonNode access(List<JsonNode> events) {
        List<JsonNode> matching = events.stream()
                .filter(event -> "com.loyaltypoints.access"
                        .equals(event.path("log").path("logger").asString(null)))
                .toList();
        if (matching.size() != 1) {
            throw new AssertionError("expected one access line, found " + matching.size() + " in " + events);
        }
        return matching.get(0);
    }
}
