package com.teknuro.bridge.validation;

import com.networknt.schema.Error;
import com.networknt.schema.ExecutionConfig;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Dialects;
import com.networknt.schema.path.NodePath;
import com.teknuro.bridge.connector.ConnectorManifest.Operation;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.StringNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Validates path and query parameters, and a JSON request body, against the connector's openapi.yaml (ADR-0004, SPEC §7.2) with the
 * networknt OpenAPI 3.1 dialect. Built once at bundle load; nothing outside the document is ever fetched.
 * Violations carry the field and the failed rule only, never the submitted value.
 */
public final class RequestValidator {

    /** {@code path} is {@code <in>.<name>}, e.g. {@code path.personId}; {@code rule} is the JSON Schema keyword. */
    public record Violation(String path, String rule) {}

    private record Param(String name, String in, boolean required, Schema schema) {}

    private record Body(boolean required, Schema schema) {}

    private static final String DOC = "urn:teknuro:bridge:openapi";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** Our own schemas, but the work per request is still capped (networknt README). */
    private static final ExecutionConfig LIMITS = ExecutionConfig.builder()
            .maxEvaluationSteps(10_000).maxEvaluationDepth(32).formatAssertionsEnabled(true).build();

    private final Map<String, List<Param>> params;
    private final Map<String, Body> bodies;

    private RequestValidator(Map<String, List<Param>> params, Map<String, Body> bodies) {
        this.params = params;
        this.bodies = bodies;
    }

    public static RequestValidator load(URL openapi, List<Operation> operations) {
        JsonNode doc = read(openapi);
        SchemaRegistry registry = SchemaRegistry.withDefaultDialect(Dialects.getOpenApi31(), b -> b
                .schemas(Map.of(DOC, JSON.writeValueAsString(doc)))
                .schemaLoader(l -> l.fetchRemoteResources(false).block(iri -> !DOC.equals(iri.toString()))));
        Map<String, List<Param>> byOperation = new HashMap<>();
        Map<String, Body> bodies = new HashMap<>();
        for (Operation op : operations) {
            String route = op.http().method() + " " + op.http().path();
            String pathItem = "/paths/" + escape(op.http().path());
            String pointer = pathItem + "/" + op.http().method().toLowerCase(Locale.ROOT);
            JsonNode operation = doc.at(pointer);
            if (operation.isMissingNode()) throw new IllegalStateException(route + " is not in openapi.yaml");
            if (operation.has("requestBody")) bodies.put(op.id(), body(doc, registry, route, pointer + "/requestBody"));
            List<Param> list = new ArrayList<>();
            collect(doc, registry, pathItem + "/parameters", list);
            collect(doc, registry, pointer + "/parameters", list);
            byOperation.put(op.id(), List.copyOf(list));
        }
        return new RequestValidator(Map.copyOf(byOperation), Map.copyOf(bodies));
    }

    /** Whether the operation declares a request body (only then is one read). */
    public boolean acceptsBody(String operationId) {
        return bodies.containsKey(operationId);
    }

    public List<Violation> validate(String operationId, Map<String, String> path, Map<String, String> query) {
        return validate(operationId, path, query, null);
    }

    /** {@code body} is the parsed JSON body, or {@code null} when there is none. */
    public List<Violation> validate(String operationId, Map<String, String> path, Map<String, String> query, JsonNode body) {
        List<Violation> violations = new ArrayList<>();
        for (Param p : params.getOrDefault(operationId, List.of())) {
            String value = ("path".equals(p.in()) ? path : query).get(p.name());
            String field = p.in() + "." + p.name();
            if (value == null) {
                if (p.required()) violations.add(new Violation(field, "required"));
                continue;
            }
            for (Error e : check(p.schema(), value)) {
                String at = e.getInstanceLocation().toString();
                violations.add(new Violation(field + (at.isEmpty() || "$".equals(at) ? "" : at), e.getKeyword()));
            }
        }
        Body spec = bodies.get(operationId);
        if (spec != null) {
            if (body == null) {
                if (spec.required()) violations.add(new Violation("body", "required"));
            } else {
                for (Error e : spec.schema().validate(body, ctx -> ctx.setExecutionConfig(LIMITS))) {
                    // instance locations are schema-defined property names ("$.filter.tag"); an unknown property is
                    // reported on its parent, so its client-chosen name never reaches the violation
                    violations.add(new Violation(bodyField(e.getInstanceLocation()), e.getKeyword()));
                }
            }
        }
        return violations;
    }

    /** {@code body}, {@code body.filter.tag}, {@code body.items[0]}. */
    private static String bodyField(NodePath at) {
        StringBuilder field = new StringBuilder("body");
        for (int i = 0; i < at.getNameCount(); i++) {
            Object element = at.getElement(i);
            field.append(element instanceof Integer index ? "[" + index + "]" : "." + element);
        }
        return field.toString();
    }

    /** Only {@code application/json} bodies, with a schema that resolves inside the document. */
    private static Body body(JsonNode doc, SchemaRegistry registry, String route, String pointer) {
        JsonNode requestBody = doc.at(pointer);
        if (requestBody.has("$ref")) {
            String ref = requestBody.get("$ref").asString();
            if (!ref.startsWith("#/")) throw new IllegalStateException("openapi.yaml: only local requestBody $refs are supported");
            pointer = ref.substring(1);
            requestBody = doc.at(pointer);
        }
        JsonNode content = requestBody.path("content");
        if (content.size() != 1 || !content.has("application/json")) {
            throw new IllegalStateException(route + ": request body must be application/json only");
        }
        Schema schema = registry.getSchema(SchemaLocation.of(DOC + "#" + pointer + "/content/application~1json/schema"));
        try {
            schema.initializeValidators(); // resolve every $ref now, nested ones included, not on first use
        } catch (RuntimeException e) {
            throw new IllegalStateException("openapi.yaml: request body schema for " + route
                    + " cannot be resolved inside the document (" + e.getClass().getSimpleName() + ")");
        }
        return new Body(requestBody.path("required").asBoolean(), schema);
    }

    /** Parameters arrive as strings: check as a string, and only on a type error retry as a JSON number or boolean. */
    private static List<Error> check(Schema schema, String value) {
        List<Error> errors = schema.validate(StringNode.valueOf(value), ctx -> ctx.setExecutionConfig(LIMITS));
        if (errors.stream().anyMatch(e -> "type".equals(e.getKeyword()))) {
            JsonNode typed = scalar(value);
            if (typed != null) errors = schema.validate(typed, ctx -> ctx.setExecutionConfig(LIMITS));
        }
        return errors;
    }

    private static JsonNode scalar(String value) {
        try {
            JsonNode node = JSON.readTree(value);
            return node != null && (node.isNumber() || node.isBoolean()) ? node : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static void collect(JsonNode doc, SchemaRegistry registry, String listPointer, List<Param> out) {
        JsonNode list = doc.at(listPointer);
        for (int i = 0; i < list.size(); i++) {
            String pointer = listPointer + "/" + i;
            JsonNode param = list.get(i);
            if (param.has("$ref")) {
                String ref = param.get("$ref").asString();
                if (!ref.startsWith("#/")) throw new IllegalStateException("openapi.yaml: only local parameter $refs are supported");
                pointer = ref.substring(1);
                param = doc.at(pointer);
            }
            String in = param.path("in").asString();
            if (!"path".equals(in) && !"query".equals(in)) continue; // headers: the correlation filter owns X-Correlation-ID
            Schema schema = registry.getSchema(SchemaLocation.of(DOC + "#" + pointer + "/schema"));
            try {
                schema.validate(StringNode.valueOf(""), ctx -> ctx.setExecutionConfig(LIMITS)); // resolve every $ref now, not per request
            } catch (RuntimeException e) {
                throw new IllegalStateException("openapi.yaml: schema for " + in + "." + param.path("name").asString()
                        + " cannot be resolved inside the document (" + e.getClass().getSimpleName() + ")");
            }
            out.add(new Param(param.path("name").asString(), in, "path".equals(in) || param.path("required").asBoolean(), schema));
        }
    }

    private static JsonNode read(URL openapi) {
        try (InputStream in = openapi.openStream()) {
            return YAMLMapper.builder().build().readTree(in);
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("openapi.yaml does not parse (" + e.getClass().getSimpleName() + ")");
        }
    }

    private static String escape(String path) {
        return path.replace("~", "~0").replace("/", "~1");
    }
}
