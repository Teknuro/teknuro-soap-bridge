package com.teknuro.bridge.connector.syntheticperson;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Dialects;
import com.teknuro.bridge.testkit.GoldenFileRunner;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.NestedTestConfiguration;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * SYNTHETIC EXAMPLE – not derived from any real system.
 * SPEC A3, §9.1-5, CONSTRAINTS C6: every response body produced here validates against the published
 * openapi.yaml, and an invalid request is a 400 problem+json that never reaches the SOAP service.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
@Import(SyntheticPersonRestContractIT.ThrowingController.class)
class SyntheticPersonRestContractIT {

    private static final String SECRET = "InternalCanary" + UUID.randomUUID().toString().replace("-", "");

    private static final String OPENAPI = "/connector/synthetic-person/openapi.yaml";

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    @DynamicPropertySource
    static void bridgeConfig(DynamicPropertyRegistry registry) {
        registry.add("bridge.connector.id", () -> "synthetic-person");
        registry.add("bridge.endpoints.person-service.url", () -> wm.baseUrl() + "/soap/person");
        registry.add("bridge.outbound.allowed-endpoints[0]", () -> wm.baseUrl() + "/soap/person");
        registry.add("bridge.ws-security.username", () -> "synthetic-user");
        registry.add("bridge.ws-security.password", () -> UUID.randomUUID().toString());
    }

    @LocalServerPort
    int port;

    private final GoldenFileRunner golden = new GoldenFileRunner(Path.of("src/test/resources/golden/get-person"));
    private final HttpClient http = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    @BeforeEach
    void stubFound() {
        wm.resetAll();
        wm.stubFor(post(urlEqualTo("/soap/person")).willReturn(aResponse()
                .withHeader("Content-Type", "text/xml; charset=UTF-8")
                .withBody("<soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\"><soap:Body>"
                        + golden.read("found/soap-response.xml").replaceFirst("(?s)<\\?xml.*?\\?>", "")
                        + "</soap:Body></soap:Envelope>")));
    }

    @Test
    void okBodyMatchesThePublishedPersonSchema() throws Exception {
        HttpResponse<String> response = get("/api/v1/persons/P000123");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(schema("#/components/schemas/Person").validate(response.body(), InputFormat.JSON)).isEmpty();
    }

    @Test
    void invalidPersonIdIsA400ProblemThatNamesTheFieldNotTheValueAndSendsNothing() throws Exception {
        HttpResponse<String> response = get("/api/v1/persons/not-an-id");

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(ct -> assertThat(ct).startsWith("application/problem+json"));
        assertThat(schema("#/components/schemas/Problem").validate(response.body(), InputFormat.JSON)).isEmpty();
        JsonNode problem = json.readTree(response.body());
        assertThat(problem.path("type").asString()).isEqualTo("urn:teknuro:bridge:error:invalid-request");
        assertThat(problem.path("status").asInt()).isEqualTo(400);
        assertThat(problem.path("correlationId").asString()).isEqualTo(response.headers().firstValue("X-Correlation-ID").orElseThrow());
        assertThat(problem.path("errors").get(0).path("path").asString()).isEqualTo("path.personId");
        assertThat(problem.path("errors").get(0).path("rule").asString()).isEqualTo("pattern");
        assertThat(response.body()).doesNotContain("not-an-id");
        assertThat(wm.getAllServeEvents()).isEmpty();
    }

    @Test
    void upstreamFailureIsA502ProblemMatchingThePublishedSchema() throws Exception {
        wm.resetAll();
        wm.stubFor(post(urlEqualTo("/soap/person")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "text/xml; charset=UTF-8").withBody("<not-soap")));

        HttpResponse<String> response = get("/api/v1/persons/P000123");

        assertThat(response.statusCode()).isEqualTo(502);
        assertThat(schema("#/components/schemas/Problem").validate(response.body(), InputFormat.JSON)).isEmpty();
        assertThat(json.readTree(response.body()).path("type").asString()).isEqualTo("urn:teknuro:bridge:error:upstream-invalid-response");
        assertThat(response.body()).doesNotContain("not-soap").doesNotContain("localhost");
    }

    @Test
    void unknownRouteIsA404ProblemThatDoesNotEchoThePath(CapturedOutput output) throws Exception {
        HttpResponse<String> response = get("/api/v1/unknown-route-xyz");

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(ct -> assertThat(ct).startsWith("application/problem+json"));
        assertThat(schema("#/components/schemas/Problem").validate(response.body(), InputFormat.JSON)).isEmpty();
        JsonNode problem = json.readTree(response.body());
        assertThat(problem.path("type").asString()).isEqualTo("urn:teknuro:bridge:error:not-found");
        assertThat(problem.path("correlationId").asString()).isEqualTo(response.headers().firstValue("X-Correlation-ID").orElseThrow());
        assertThat(response.body()).doesNotContain("unknown-route-xyz");
        assertThat(wm.getAllServeEvents()).isEmpty();
        assertSummaryLine(output, "404");
    }

    @Test
    void wrongMethodIsA405ProblemWithAllowHeader(CapturedOutput output) throws Exception {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/persons/P000123"))
                .DELETE().build(), HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(405);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(ct -> assertThat(ct).startsWith("application/problem+json"));
        assertThat(response.headers().firstValue("Allow")).hasValue("GET");
        assertThat(schema("#/components/schemas/Problem").validate(response.body(), InputFormat.JSON)).isEmpty();
        JsonNode problem = json.readTree(response.body());
        assertThat(problem.path("type").asString()).isEqualTo("urn:teknuro:bridge:error:method-not-allowed");
        assertThat(problem.path("correlationId").asString()).isEqualTo(response.headers().firstValue("X-Correlation-ID").orElseThrow());
        assertThat(wm.getAllServeEvents()).isEmpty();
        assertSummaryLine(output, "405");
    }

    @Test
    void searchOkBodyMatchesThePublishedPersonListSchema() throws Exception {
        wm.stubFor(post(urlEqualTo("/soap/person")).atPriority(1).withHeader("SOAPAction", containing("#FindPersons"))
                .willReturn(aResponse().withHeader("Content-Type", "text/xml; charset=UTF-8")
                        .withBody("<soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\"><soap:Body>"
                                + new GoldenFileRunner(Path.of("src/test/resources/golden/search-persons")).read("found/soap-response.xml")
                                        .replaceFirst("(?s)<\\?xml.*?\\?>", "")
                                + "</soap:Body></soap:Envelope>")));

        HttpResponse<String> response = postSearch("application/json", "{\"familyName\":\"Example\"}");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(schema("#/components/schemas/PersonList").validate(response.body(), InputFormat.JSON)).isEmpty();
    }

    @Test
    void searchWithAnUnknownPropertyIsA400ProblemThatNamesNeitherPropertyNorValueAndSendsNothing() throws Exception {
        HttpResponse<String> response = postSearch("application/json", "{\"familyName\":\"Example\",\"secretKey42\":\"secretValue42\"}");

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(schema("#/components/schemas/Problem").validate(response.body(), InputFormat.JSON)).isEmpty();
        assertThat(json.readTree(response.body()).path("errors").get(0).path("rule").asString()).isEqualTo("additionalProperties");
        assertThat(response.body()).doesNotContain("secretKey42").doesNotContain("secretValue42");
        assertThat(wm.getAllServeEvents()).isEmpty();
    }

    @Test
    void searchWithANonJsonBodyIsA415ProblemMatchingThePublishedSchema() throws Exception {
        HttpResponse<String> response = postSearch("text/plain", "familyName=Example");

        assertThat(response.statusCode()).isEqualTo(415);
        assertThat(schema("#/components/schemas/Problem").validate(response.body(), InputFormat.JSON)).isEmpty();
        assertThat(json.readTree(response.body()).path("type").asString()).isEqualTo("urn:teknuro:bridge:error:unsupported-media-type");
        assertThat(wm.getAllServeEvents()).isEmpty();
    }

    @Test
    void searchWithAnOversizedBodyIsA413ProblemMatchingThePublishedSchema() throws Exception {
        HttpResponse<String> response = postSearch("application/json", "{\"familyName\":\"" + "a".repeat(256 * 1024) + "\"}");

        assertThat(response.statusCode()).isEqualTo(413);
        assertThat(schema("#/components/schemas/Problem").validate(response.body(), InputFormat.JSON)).isEmpty();
        assertThat(json.readTree(response.body()).path("type").asString()).isEqualTo("urn:teknuro:bridge:error:payload-too-large");
        assertThat(wm.getAllServeEvents()).isEmpty();
    }

    @Test
    void unexpectedExceptionIsA500InternalErrorProblemWithoutItsMessage() throws Exception {
        HttpResponse<String> response = get("/test-only/boom");

        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(ct -> assertThat(ct).startsWith("application/problem+json"));
        assertThat(schema("#/components/schemas/Problem").validate(response.body(), InputFormat.JSON)).isEmpty();
        JsonNode problem = json.readTree(response.body());
        assertThat(problem.path("type").asString()).isEqualTo("urn:teknuro:bridge:error:internal-error");
        assertThat(problem.path("correlationId").asString()).isEqualTo(response.headers().firstValue("X-Correlation-ID").orElseThrow());
        assertThat(response.body()).doesNotContain(SECRET).doesNotContain("IllegalStateException");
    }

    /** Own context on a bundle copy whose request XSLT emits an element the XSD doesn't allow (a connector bug). */
    @Nested
    @NestedTestConfiguration(NestedTestConfiguration.EnclosingConfiguration.OVERRIDE)
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    @ActiveProfiles("test")
    class WithABrokenRequestMapping {

        static final String ID = "synthetic-person-broken-mapping";

        static {
            FastBundle.edit(FastBundle.copyAs(ID), "xslt/get-person.request.xsl",
                    x -> x.replace("<p:personId>", "<p:unexpected>").replace("</p:personId>", "</p:unexpected>"));
        }

        @DynamicPropertySource
        static void brokenConfig(DynamicPropertyRegistry registry) {
            registry.add("bridge.connector.id", () -> ID);
            registry.add("bridge.endpoints.person-service.url", () -> wm.baseUrl() + "/soap/person");
            registry.add("bridge.outbound.allowed-endpoints[0]", () -> wm.baseUrl() + "/soap/person");
            registry.add("bridge.ws-security.username", () -> "synthetic-user");
            registry.add("bridge.ws-security.password", () -> UUID.randomUUID().toString());
        }

        @LocalServerPort
        int brokenPort;

        @Test
        void xsdInvalidRequestMappingIsA500MappingErrorProblemAndSendsNothing() throws Exception {
            wm.resetAll();

            HttpResponse<String> response = http.send(HttpRequest.newBuilder(
                    URI.create("http://localhost:" + brokenPort + "/api/v1/persons/P000123")).GET().build(), HttpResponse.BodyHandlers.ofString());

            assertThat(response.statusCode()).isEqualTo(500);
            assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(ct -> assertThat(ct).startsWith("application/problem+json"));
            assertThat(schema("#/components/schemas/Problem").validate(response.body(), InputFormat.JSON)).isEmpty();
            JsonNode problem = json.readTree(response.body());
            assertThat(problem.path("type").asString()).isEqualTo("urn:teknuro:bridge:error:mapping-error");
            assertThat(problem.path("correlationId").asString()).isEqualTo(response.headers().firstValue("X-Correlation-ID").orElseThrow());
            assertThat(response.body()).doesNotContain("P000123").doesNotContain("unexpected");
            assertThat(wm.getAllServeEvents()).isEmpty();
        }
    }

    /** TEST ONLY: an endpoint that fails in a way the bridge doesn't anticipate, to reach the internal-error handler. */
    @RestController
    static class ThrowingController {
        @GetMapping("/test-only/boom")
        String boom() {
            throw new IllegalStateException(SECRET);
        }
    }

    // --- helpers ---

    /** Exactly one summary line for this status: outcome invalid_request and no route template (none matched). */
    private void assertSummaryLine(CapturedOutput output, String status) {
        List<JsonNode> lines = output.getAll().lines().filter(l -> l.startsWith("{")).map(json::readTree)
                .filter(n -> "request completed".equals(n.path("message").asString()))
                .filter(n -> status.equals(field(n, "http.status"))).toList();
        assertThat(lines).hasSize(1);
        assertThat(field(lines.getFirst(), "outcome")).isEqualTo("invalid_request");
        assertThat(field(lines.getFirst(), "http.route")).isNull();
    }

    /** ECS output may nest dotted keys or keep them flat. */
    private static String field(JsonNode line, String dotted) {
        JsonNode flat = line.get(dotted);
        if (flat != null) return flat.asString();
        JsonNode node = line;
        for (String part : dotted.split("\\.")) node = node.path(part);
        return node.isMissingNode() ? null : node.asString();
    }

    private HttpResponse<String> postSearch(String contentType, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/persons/search"))
                .header("Content-Type", contentType).POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    /** A schema from the published openapi.yaml, nothing fetched remotely. */
    private static Schema schema(String pointer) throws IOException {
        String doc;
        try (InputStream in = SyntheticPersonRestContractIT.class.getResourceAsStream(OPENAPI)) {
            doc = JsonMapper.builder().build().writeValueAsString(YAMLMapper.builder().build().readTree(in));
        }
        SchemaRegistry registry = SchemaRegistry.withDefaultDialect(Dialects.getOpenApi31(),
                b -> b.schemas(Map.of("urn:test:openapi", doc)).schemaLoader(l -> l.fetchRemoteResources(false)));
        return registry.getSchema(SchemaLocation.of("urn:test:openapi" + pointer));
    }
}
