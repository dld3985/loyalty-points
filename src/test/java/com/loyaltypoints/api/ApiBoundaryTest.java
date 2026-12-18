package com.loyaltypoints.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.loyaltypoints.api.model.ActivityItem;
import com.loyaltypoints.api.model.BalanceResponse;
import com.loyaltypoints.api.model.CustomerListResponse;
import com.loyaltypoints.api.model.DebtItem;
import com.loyaltypoints.api.model.GrantItem;
import com.loyaltypoints.api.model.HistoryPage;
import com.loyaltypoints.api.model.LedgerItem;
import com.loyaltypoints.api.model.PointAllocation;
import com.loyaltypoints.api.model.ProgramResponse;
import com.loyaltypoints.api.model.PurchaseItem;
import com.loyaltypoints.api.model.PurchaseRequest;
import com.loyaltypoints.api.model.PurchaseResponse;
import com.loyaltypoints.api.model.RedemptionItem;
import com.loyaltypoints.api.model.RedemptionRequest;
import com.loyaltypoints.api.model.RedemptionResponse;
import com.loyaltypoints.api.model.RefundItem;
import com.loyaltypoints.api.model.RefundRequest;
import com.loyaltypoints.api.model.RefundResponse;
import com.loyaltypoints.api.model.RewardListResponse;
import com.loyaltypoints.api.model.RewardResponse;
import com.loyaltypoints.api.model.TierResponse;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.yaml.snakeyaml.Yaml;

/**
 * The line between what the service works with and what goes over HTTP. Nothing but the API
 * model crosses it, and the API model is the published description: the same fields, by the
 * same names, in docs/openapi.yaml. Runs without the application or a database.
 */
class ApiBoundaryTest {

    private static final String MODEL_PACKAGE = PurchaseResponse.class.getPackageName();

    /** Each kind of answer or request body, and the schema that documents it. */
    private static final Map<Class<?>, List<String>> DOCUMENTED_AS = documentedAs();

    private static Map<Class<?>, List<String>> documentedAs() {
        Map<Class<?>, List<String>> schemas = new LinkedHashMap<>();
        schemas.put(PurchaseRequest.class, List.of("PurchaseRequest"));
        schemas.put(RedemptionRequest.class, List.of("RedemptionRequest"));
        schemas.put(RefundRequest.class, List.of("RefundRequest"));
        schemas.put(PurchaseResponse.class, List.of("PurchaseResult"));
        schemas.put(BalanceResponse.class, List.of("BalanceResult"));
        schemas.put(TierResponse.class, List.of("TierResult"));
        schemas.put(RewardResponse.class, List.of("Reward"));
        schemas.put(RewardListResponse.class, List.of("RewardList"));
        schemas.put(ProgramResponse.class, List.of("Program"));
        schemas.put(RedemptionResponse.class, List.of("RedemptionResult"));
        schemas.put(RefundResponse.class, List.of("RefundResult"));
        schemas.put(PointAllocation.class, List.of("Allocation"));
        schemas.put(PurchaseItem.class, List.of("PurchaseRecord"));
        schemas.put(GrantItem.class, List.of("Grant"));
        schemas.put(RedemptionItem.class, List.of("RedemptionRecord"));
        schemas.put(RefundItem.class, List.of("RefundRecord"));
        schemas.put(DebtItem.class, List.of("DebtEntry"));
        schemas.put(LedgerItem.class, List.of("LedgerEntry"));
        schemas.put(ActivityItem.class, List.of("ActivityEntry"));
        schemas.put(CustomerListResponse.class, List.of("CustomerList"));
        schemas.put(
                HistoryPage.class,
                List.of(
                        "PurchaseHistory",
                        "GrantHistory",
                        "RedemptionHistory",
                        "RefundHistory",
                        "DebtHistory",
                        "LedgerHistory",
                        "ActivityHistory"));
        return schemas;
    }

    @Test
    @DisplayName(
            "Every operation takes and returns the API model and nothing else: no service or repository type reaches the wire")
    void operationsSpeakOnlyTheApiModel() {
        List<String> strays = new ArrayList<>();
        int operations = 0;
        for (Class<?> controller :
                List.of(CustomerPointsController.class, HistoryController.class, ProgramController.class)) {
            for (Method method : controller.getDeclaredMethods()) {
                if (!isOperation(method)) {
                    continue;
                }
                operations++;
                List<Type> exchanged = new ArrayList<>(List.of(method.getGenericReturnType()));
                for (Parameter parameter : method.getParameters()) {
                    if (parameter.isAnnotationPresent(RequestBody.class)) {
                        exchanged.add(parameter.getParameterizedType());
                    }
                }
                for (Type type : exchanged) {
                    classesIn(type)
                            .filter(used -> !used.getPackageName().equals(MODEL_PACKAGE)
                                    && !used.getPackageName().startsWith("java.")
                                    && !used.getPackageName().startsWith("org.springframework.http"))
                            .forEach(used ->
                                    strays.add(controller.getSimpleName() + "." + method.getName() + ": " + used));
                }
            }
        }

        assertThat(operations).isEqualTo(15);
        assertThat(strays).isEmpty();
        // The one other thing a caller can receive is a problem document, which is the framework's type.
        assertThat(ProblemDetail.class.getPackageName()).startsWith("org.springframework.http");
    }

    private static boolean isOperation(Method method) {
        return Arrays.stream(method.getAnnotations())
                .anyMatch(annotation -> annotation.annotationType().isAnnotationPresent(RequestMapping.class));
    }

    private static Stream<Class<?>> classesIn(Type type) {
        if (type instanceof ParameterizedType parameterized) {
            return Stream.concat(
                    classesIn(parameterized.getRawType()),
                    Arrays.stream(parameterized.getActualTypeArguments()).flatMap(ApiBoundaryTest::classesIn));
        }
        return type instanceof Class<?> used && !used.isPrimitive() ? Stream.of(used) : Stream.empty();
    }

    @Test
    @DisplayName(
            "The API model and the API description name exactly the same fields, in requests as well as answers, and no model class is undocumented")
    void apiModelIsThePublishedDescription() throws IOException {
        Map<String, Object> spec = new Yaml().load(Files.readString(Path.of("docs", "openapi.yaml")));
        List<String> differences = new ArrayList<>();
        Set<Class<?>> compared = new HashSet<>();

        DOCUMENTED_AS.forEach((model, schemas) ->
                schemas.forEach(schema -> compare(spec, model, schema(spec, schema), schema, differences, compared)));

        assertThat(differences).isEmpty();
        assertThat(modelClasses())
                .isNotEmpty()
                .allSatisfy(model ->
                        assertThat(compared).as("compared with a schema").contains(model));
    }

    /** Field names on both sides, then the same again for every part that is itself an object. */
    private static void compare(
            Map<String, Object> spec,
            Class<?> model,
            Map<String, Object> schema,
            String where,
            List<String> differences,
            Set<Class<?>> compared) {
        compared.add(model);
        Map<String, Object> properties = at(resolve(spec, schema), "properties");
        Set<String> modelled = Arrays.stream(model.getRecordComponents())
                .map(RecordComponent::getName)
                .collect(Collectors.toCollection(TreeSet::new));
        if (!modelled.equals(new TreeSet<>(properties.keySet()))) {
            differences.add(where + ": the model has " + modelled + ", the description has "
                    + new TreeSet<>(properties.keySet()));
            return;
        }
        for (RecordComponent component : model.getRecordComponents()) {
            classesIn(component.getGenericType())
                    .filter(Class::isRecord)
                    .findFirst()
                    .ifPresent(part -> compare(
                            spec,
                            part,
                            at(properties, component.getName()),
                            where + "." + component.getName(),
                            differences,
                            compared));
        }
    }

    /** Follows a reference, and steps into an array, to reach the object a property describes. */
    private static Map<String, Object> resolve(Map<String, Object> spec, Map<String, Object> schema) {
        Map<String, Object> current = schema;
        while (current.containsKey("$ref") || "array".equals(current.get("type"))) {
            if (current.containsKey("$ref")) {
                String name = current.get("$ref").toString();
                current = schema(spec, name.substring(name.lastIndexOf('/') + 1));
            } else if (at(current, "items").containsKey("$ref")
                    || "object".equals(at(current, "items").get("type"))) {
                current = at(current, "items");
            } else {
                return current;
            }
        }
        return current;
    }

    private static Map<String, Object> schema(Map<String, Object> spec, String name) {
        return at(at(at(spec, "components"), "schemas"), name);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> at(Map<String, Object> node, String key) {
        Object value = node.get(key);
        return value instanceof Map<?, ?> ? (Map<String, Object>) value : Map.of();
    }

    /** Every record in the API model package, nested ones included. */
    private static List<Class<?>> modelClasses() throws IOException {
        Path directory = Path.of("src", "main", "java", MODEL_PACKAGE.replace('.', '/'));
        List<Class<?>> classes = new ArrayList<>();
        try (Stream<Path> files = Files.list(directory)) {
            for (Path file : files.toList()) {
                String name = file.getFileName().toString().replace(".java", "");
                try {
                    Class<?> top = Class.forName(MODEL_PACKAGE + "." + name);
                    classes.add(top);
                    classes.addAll(List.of(top.getDeclaredClasses()));
                } catch (ClassNotFoundException e) {
                    throw new IllegalStateException("No class for " + file, e);
                }
            }
        }
        return classes;
    }
}
