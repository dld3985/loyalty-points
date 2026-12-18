package com.loyaltypoints.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.loyaltypoints.domain.ErrorCode;
import com.loyaltypoints.support.Http;
import com.loyaltypoints.support.Http.Response;
import com.loyaltypoints.support.TestApp;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * docs/openapi.yaml is written by hand and is what the Swagger UI page offers to try. These
 * tests stop it drifting from the service in the ways that would mislead someone using that
 * page: a route that is not there, or not listed; an error code that is not documented; an
 * answer with a field the description does not mention, or without one it promises; a reward
 * offered to choose from that the example program does not have, or at another cost.
 * They do not check request shapes, value constraints, or which codes each operation lists.
 */
@Tag("integration")
class OpenApiContractIT {

    private static final Set<String> METHODS = Set.of("get", "post", "put", "patch", "delete");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @SuppressWarnings("unchecked")
    private static Map<String, Object> at(Map<String, Object> node, String... keys) {
        Map<String, Object> current = node;
        for (String key : keys) {
            current = (Map<String, Object>) current.get(key);
        }
        return current;
    }

    private static Map<String, Object> description() throws IOException {
        return new Yaml().load(Files.readString(Path.of("docs", "openapi.yaml")));
    }

    @Test
    @DisplayName("The API description lists exactly the routes the service serves under /api")
    @SuppressWarnings("unchecked")
    void describedRoutesAreTheServedRoutes() throws IOException {
        Set<String> described = new TreeSet<>();
        at(description(), "paths")
                .forEach((path, operations) -> ((Map<String, Object>) operations)
                        .keySet().stream()
                                .filter(METHODS::contains)
                                .forEach(method -> described.add(method.toUpperCase() + " " + path)));

        Set<String> served = new TreeSet<>();
        RequestMappingHandlerMapping mapping =
                TestApp.shared().bean("requestMappingHandlerMapping", RequestMappingHandlerMapping.class);
        for (RequestMappingInfo info : mapping.getHandlerMethods().keySet()) {
            for (String path : info.getPatternValues()) {
                for (RequestMethod method : info.getMethodsCondition().getMethods()) {
                    if (path.startsWith("/api/")) {
                        served.add(method.name() + " " + path);
                    }
                }
            }
        }

        assertThat(served).isNotEmpty();
        assertThat(described).isEqualTo(served);
    }

    @Test
    @DisplayName(
            "Real answers have exactly the fields the API description documents, with the documented types, and so do its own examples")
    void realAnswersAndExamplesHaveTheDescribedShapes() throws IOException {
        Map<String, Object> spec = description();
        Http api = TestApp.shared().http();
        String customer = TestApp.unique("shape");
        String order = TestApp.unique("order");
        String small = TestApp.unique("order");
        String top = TestApp.unique("shape-top");
        String purchases = "/api/v1/customers/" + customer + "/purchases";
        List<String> problems = new ArrayList<>();

        // Every kind of answer, including the variants in which an optional part is absent.
        Map<String, Response> answers = new LinkedHashMap<>();
        answers.put("PurchaseResult", api.earn(customer, order, "620.00"));
        answers.put("PurchaseResult (no points earned)", api.earn(customer, small, "0.50"));
        answers.put("BalanceResult", api.balance(customer));
        answers.put("TierResult", api.tier(customer));
        answers.put("RedemptionResult", api.redeem(customer, "shape-key", "tote-bag"));
        answers.put("RefundResult", api.refund(customer, order, TestApp.unique("refund"), "620.00"));
        answers.put("BalanceResult (owing, nothing to expire)", api.balance(customer));
        api.earn(top, TestApp.unique("order"), "5000.00");
        answers.put("TierResult (top tier)", api.tier(top));
        answers.put("Problem (validation)", api.earn(customer, TestApp.unique("order"), "1.005"));
        answers.put("Problem (insufficient points)", api.redeem(customer, "shape-key-2", "free-coffee"));
        answers.put("Problem (refund exceeds)", api.refund(customer, small, TestApp.unique("refund"), "9.00"));
        answers.put("Problem (not found)", api.balance(TestApp.unique("nobody")));
        answers.put("Problem (malformed)", api.postJson(purchases, "{\"amount\":"));
        answers.put(
                "Problem (wrong currency)",
                api.postJson(
                        purchases,
                        "{\"purchaseId\":\"" + TestApp.unique("order") + "\",\"amount\":1,\"currency\":\"EUR\"}"));
        answers.put("Problem (media type)", api.send("POST", purchases, "<a/>", "application/xml"));
        answers.put("Problem (not acceptable)", api.get("/api/v1/rewards", "Accept", "text/html"));
        answers.put("Problem (refused by the container)", api.get("/api/v1/customers/a%00b/balance"));
        answers.forEach((label, answer) ->
                check(spec, schema(spec, label.replaceAll(" \\(.*", "")), answer.json(), label, problems));
        check(spec, schema(spec, "RewardList"), api.get("/api/v1/rewards").json(), "RewardList", problems);
        check(spec, schema(spec, "Program"), api.get("/api/v1/program").json(), "Program", problems);

        // The examples a reader sees must be as true as the real answers.
        at(spec, "components", "schemas").forEach((name, schema) -> {
            if (((Map<?, ?>) schema).containsKey("example")) {
                check(
                        spec,
                        schema(spec, name),
                        JSON.valueToTree(((Map<?, ?>) schema).get("example")),
                        name + " example",
                        problems);
            }
        });
        at(spec, "components", "responses").forEach((name, response) -> {
            Object example = at(at(spec, "components", "responses", name), "content", "application/problem+json")
                    .get("example");
            if (example != null) {
                check(spec, schema(spec, "Problem"), JSON.valueToTree(example), name + " response example", problems);
            }
        });

        assertThat(answers.values())
                .extracting(Response::status)
                .containsExactly(201, 201, 200, 200, 201, 201, 200, 200, 400, 409, 409, 404, 400, 422, 415, 406, 400);
        assertThat(problems).isEmpty();
    }

    @Test
    @DisplayName(
            "The history views and the customer list return exactly the fields the API description documents, with their optional parts present")
    void historyViewsHaveTheDescribedShapes() throws IOException {
        Map<String, Object> spec = description();
        Http api = TestApp.shared().http();
        String customer = TestApp.unique("shape");
        String order = TestApp.unique("order");
        // Every kind of record: a redemption, a refund that leaves a debt, and a purchase carrying
        // the caller's own time that pays the debt off, so the debt view has both kinds of entry.
        api.earn(customer, order, "620.00");
        api.redeem(customer, "shape-key", "tote-bag");
        api.refund(customer, order, TestApp.unique("refund"), "620.00");
        api.postJson(
                "/api/v1/customers/" + customer + "/purchases",
                "{\"purchaseId\":\"" + TestApp.unique("order")
                        + "\",\"amount\":400,\"currency\":\"USD\",\"occurredAt\":\"2026-01-05T10:00:00Z\"}");
        // A second customer, so that a list of one customer per page has a page to follow.
        api.earn(TestApp.unique("shape"), TestApp.unique("order"), "1.00");
        List<String> problems = new ArrayList<>();

        Map<String, Response> answers = new LinkedHashMap<>();
        answers.put("PurchaseHistory", api.history(customer, "purchases"));
        answers.put("GrantHistory", api.history(customer, "grants"));
        answers.put("RedemptionHistory", api.history(customer, "redemptions"));
        answers.put("RefundHistory", api.history(customer, "refunds"));
        answers.put("DebtHistory", api.history(customer, "debt"));
        answers.put("ActivityHistory", api.history(customer, "activity"));
        answers.put("ActivityHistory (first of several pages)", api.history(customer, "activity?limit=1"));
        answers.put(
                "CustomerList (first of several pages)",
                TestApp.listingCustomers().http().get("/api/v1/customers?limit=1"));
        answers.forEach((label, answer) ->
                check(spec, schema(spec, label.replaceAll(" \\(.*", "")), answer.json(), label, problems));

        assertThat(answers.values()).extracting(Response::status).containsOnly(200);
        // The optional parts were really there to be checked, not merely allowed to be absent.
        assertThat(answers.get("PurchaseHistory").body()).contains("\"occurredAt\"");
        assertThat(answers.get("DebtHistory").body()).contains("\"OWED\"", "\"REPAID\"");
        assertThat(answers.get("ActivityHistory").body()).contains("\"purchase\"", "\"redemption\"", "\"refund\"");
        assertThat(answers.get("ActivityHistory (first of several pages)").body())
                .contains("\"nextBefore\"");
        assertThat(answers.get("CustomerList (first of several pages)").body()).contains("\"nextAfter\"");
        assertThat(problems).isEmpty();
    }

    @Test
    @DisplayName(
            "The rewards offered to choose from when redeeming are the example program's catalog, by name and cost, the walkthrough's first")
    @SuppressWarnings("unchecked")
    void rewardsOfferedForRedemptionAreTheExampleCatalog() throws IOException {
        Map<String, Object> examples = at(
                description(),
                "paths",
                "/api/v1/customers/{customerId}/redemptions",
                "post",
                "requestBody",
                "content",
                "application/json",
                "examples");
        List<String> offered = new ArrayList<>();
        examples.values().forEach(example -> {
            Map<String, Object> entry = (Map<String, Object>) example;
            offered.add(((Map<String, Object>) entry.get("value")).get("rewardCode") + ": " + entry.get("summary"));
        });

        Map<String, Object> program = new Yaml().load(Files.readString(Path.of("deploy", "program", "program.yaml")));
        List<String> catalog = new ArrayList<>();
        for (Map<String, Object> reward :
                (List<Map<String, Object>>) at(program, "loyalty").get("rewards")) {
            boolean active = !Boolean.FALSE.equals(reward.get("active"));
            catalog.add(reward.get("code") + ": " + reward.get("name")
                    + (active ? ", " + reward.get("cost-points") + " points" : ", refused as REWARD_UNAVAILABLE"));
        }

        assertThat(offered).containsExactlyInAnyOrderElementsOf(catalog);
        // docs/demo.md redeems whichever reward the page offers first.
        assertThat(offered.get(0)).startsWith("tote-bag: ");
    }

    private static Map<String, Object> schema(Map<String, Object> spec, String name) {
        return at(spec, "components", "schemas", name);
    }

    /** Compares one JSON value with its schema: no undocumented field, no missing required one, the right types. */
    @SuppressWarnings("unchecked")
    private static void check(
            Map<String, Object> spec, Map<String, Object> schema, JsonNode value, String where, List<String> problems) {
        if (schema.containsKey("$ref")) {
            String name = schema.get("$ref").toString();
            check(spec, schema(spec, name.substring(name.lastIndexOf('/') + 1)), value, where, problems);
            return;
        }
        switch (schema.get("type").toString()) {
            case "object" -> {
                if (!value.isObject()) {
                    problems.add(where + " should be an object");
                    return;
                }
                Map<String, Object> properties = at(schema, "properties");
                for (Object required : (List<Object>) schema.getOrDefault("required", List.of())) {
                    if (!value.has(required.toString())) {
                        problems.add(where + "." + required + " is documented as always present but is absent");
                    }
                }
                value.properties().forEach(field -> {
                    if (!properties.containsKey(field.getKey())) {
                        problems.add(where + "." + field.getKey() + " is returned but not documented");
                    } else {
                        check(
                                spec,
                                (Map<String, Object>) properties.get(field.getKey()),
                                field.getValue(),
                                where + "." + field.getKey(),
                                problems);
                    }
                });
            }
            case "array" -> value.forEach(element -> check(spec, at(schema, "items"), element, where + "[]", problems));
            case "string" -> {
                if (!value.isString()) {
                    problems.add(where + " should be a string");
                } else if (schema.containsKey("enum")
                        && !((List<Object>) schema.get("enum")).contains(value.asString())) {
                    problems.add(where + " is " + value.asString() + ", which is not one of the documented values");
                }
            }
            case "integer" -> require(value.isIntegralNumber(), where + " should be a whole number", problems);
            case "number" -> require(value.isNumber(), where + " should be a number", problems);
            case "boolean" -> require(value.isBoolean(), where + " should be true or false", problems);
            default -> problems.add(where + " has a schema type this check does not know: " + schema.get("type"));
        }
    }

    private static void require(boolean ok, String problem, List<String> problems) {
        if (!ok) {
            problems.add(problem);
        }
    }

    @Test
    @DisplayName("The API description lists exactly the error codes the service can return")
    void describedErrorCodesAreTheServiceCodes() throws IOException {
        Object codes = at(description(), "components", "schemas", "Problem", "properties", "code")
                .get("enum");

        assertThat((List<?>) codes)
                .map(Object::toString)
                .containsExactlyInAnyOrderElementsOf(
                        Arrays.stream(ErrorCode.values()).map(Enum::name).collect(Collectors.toList()));
    }
}
