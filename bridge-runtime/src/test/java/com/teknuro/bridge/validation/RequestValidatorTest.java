package com.teknuro.bridge.validation;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.teknuro.bridge.connector.ConnectorManifest.Http;
import com.teknuro.bridge.connector.ConnectorManifest.Operation;
import com.teknuro.bridge.validation.RequestValidator.Violation;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

/** SPEC §7.2, ADR-0004: path and query checked against openapi.yaml; violations name the field and rule only. */
class RequestValidatorTest {

    private static final String PATH = "/api/v1/things/{thingId}";
    private static final Operation GET_THING = op("get-thing", "GET", PATH);

    @RegisterExtension
    static WireMockExtension canary = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    @TempDir
    Path tmp;

    @AfterEach
    void noRemoteFetch() {
        assertThat(canary.getAllServeEvents()).isEmpty();
    }

    @Test
    void validPathParameterPasses() throws Exception {
        assertThat(validator(params("")).validate("get-thing", Map.of("thingId", "T123"), Map.of())).isEmpty();
    }

    @Test
    void patternViolationNamesFieldAndRuleButNotTheValue() throws Exception {
        List<Violation> violations = validator(params("")).validate("get-thing", Map.of("thingId", "secret-value-42"), Map.of());

        assertThat(violations).containsExactly(new Violation("path.thingId", "pattern"));
        assertThat(violations.toString()).doesNotContain("secret-value-42");
    }

    @Test
    void queryParametersAreTypedLooselyAndRequiredIsEnforced() throws Exception {
        RequestValidator v = validator(params("""
                        - name: limit
                          in: query
                          required: true
                          schema: { type: integer, minimum: 10, maximum: 50 }
                """));

        assertThat(v.validate("get-thing", Map.of("thingId", "T123"), Map.of("limit", "20"))).isEmpty();
        assertThat(v.validate("get-thing", Map.of("thingId", "T123"), Map.of("limit", "abc")))
                .containsExactly(new Violation("query.limit", "type"));
        assertThat(v.validate("get-thing", Map.of("thingId", "T123"), Map.of("limit", "3")))
                .containsExactly(new Violation("query.limit", "minimum"));
        assertThat(v.validate("get-thing", Map.of("thingId", "T123"), Map.of()))
                .containsExactly(new Violation("query.limit", "required"));
    }

    @Test
    void routeMissingFromTheOpenApiDocumentFailsLoading() throws Exception {
        URL doc = write(params(""));

        assertThatThrownBy(() -> RequestValidator.load(doc, List.of(op("other", "GET", "/api/v1/other"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("GET /api/v1/other is not in openapi.yaml");
    }

    @Test
    void nonJsonRequestBodiesAreRefusedAtLoad() throws Exception {
        URL doc = write(params("").replace("      responses:",
                "      requestBody:\n        content:\n          application/xml:\n            schema: { type: object }\n      responses:"));

        assertThatThrownBy(() -> RequestValidator.load(doc, List.of(GET_THING)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("request body");
    }

    @Test
    void remoteSchemaReferenceIsNeverFetched() throws Exception {
        URL doc = write(params("").replace("$ref: '#/components/schemas/ThingId'", "$ref: '" + canary.baseUrl() + "/evil.json'"));

        assertThatThrownBy(() -> RequestValidator.load(doc, List.of(GET_THING)).validate("get-thing", Map.of("thingId", "T123"), Map.of()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void validBodyPasses() throws Exception {
        assertThat(bodyValidator(BODY_SCHEMA).validate("search", Map.of(), Map.of(), json("{\"name\":\"widget\",\"filter\":{\"tag\":\"a\"}}"))).isEmpty();
    }

    @Test
    void unknownPropertyIsAdditionalPropertiesWithoutEchoingItsName() throws Exception {
        List<Violation> violations = bodyValidator(BODY_SCHEMA).validate("search", Map.of(), Map.of(), json("{\"name\":\"w\",\"secretKey42\":1}"));

        assertThat(violations).containsExactly(new Violation("body", "additionalProperties"));
        assertThat(violations.toString()).doesNotContain("secretKey42");
    }

    @Test
    void wrongTypeNamesTheFieldThroughALocalRef() throws Exception {
        RequestValidator v = bodyValidator(BODY_SCHEMA);

        assertThat(v.validate("search", Map.of(), Map.of(), json("{\"name\":5}"))).containsExactly(new Violation("body.name", "type"));
        assertThat(v.validate("search", Map.of(), Map.of(), json("{\"name\":\"w\",\"filter\":{\"tag\":7}}")))
                .containsExactly(new Violation("body.filter.tag", "type"));
    }

    @Test
    void missingRequiredBodyIsReported() throws Exception {
        assertThat(bodyValidator(BODY_SCHEMA).validate("search", Map.of(), Map.of(), null)).containsExactly(new Violation("body", "required"));
    }

    @Test
    void remoteSchemaReferenceInABodyIsNeverFetched() throws Exception {
        URL doc = write(BODY_SCHEMA.replace("$ref: '#/components/schemas/Filter'", "$ref: '" + canary.baseUrl() + "/evil.json'"));

        assertThatThrownBy(() -> RequestValidator.load(doc, List.of(SEARCH)).validate("search", Map.of(), Map.of(), json("{\"name\":\"w\"}")))
                .isInstanceOf(IllegalStateException.class);
    }

    // --- helpers ---

    private static final Operation SEARCH = op("search", "POST", "/api/v1/things/search");

    /** POST with a required JSON body: Search (closed object) with a nested Filter reached by a local $ref. */
    private static final String BODY_SCHEMA = """
            openapi: 3.1.0
            info: { title: t, version: '1' }
            paths:
              /api/v1/things/search:
                post:
                  requestBody:
                    required: true
                    content:
                      application/json:
                        schema: { $ref: '#/components/schemas/Search' }
                  responses:
                    '200': { description: ok }
            components:
              schemas:
                Search:
                  type: object
                  additionalProperties: false
                  required: [name]
                  properties:
                    name: { type: string, maxLength: 20 }
                    filter: { $ref: '#/components/schemas/Filter' }
                Filter:
                  type: object
                  additionalProperties: false
                  properties:
                    tag: { type: string }
            """;

    private RequestValidator bodyValidator(String yaml) throws Exception {
        return RequestValidator.load(write(yaml), List.of(SEARCH));
    }

    private static tools.jackson.databind.JsonNode json(String text) {
        return tools.jackson.databind.json.JsonMapper.builder().build().readTree(text);
    }

    private RequestValidator validator(String yaml) throws Exception {
        return RequestValidator.load(write(yaml), List.of(GET_THING));
    }

    private URL write(String yaml) throws Exception {
        return Files.writeString(tmp.resolve("openapi.yaml"), yaml).toUri().toURL();
    }

    /** A document with the thingId path parameter plus {@code extraParams} (YAML list items). */
    private static String params(String extraParams) {
        return """
                openapi: 3.1.0
                info: { title: t, version: '1' }
                paths:
                  /api/v1/things/{thingId}:
                    get:
                      parameters:
                        - name: thingId
                          in: path
                          required: true
                          schema: { $ref: '#/components/schemas/ThingId' }
                """ + extraParams + """
                      responses:
                        '200': { description: ok }
                components:
                  schemas:
                    ThingId: { type: string, pattern: '^T[0-9]{3}$' }
                """;
    }

    private static Operation op(String id, String method, String path) {
        return new Operation(id, new Http(method, path), null, null, null, null, null, null);
    }
}
