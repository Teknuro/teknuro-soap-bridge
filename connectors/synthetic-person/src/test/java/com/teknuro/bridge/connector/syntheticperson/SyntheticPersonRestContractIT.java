package com.teknuro.bridge.connector.syntheticperson;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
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
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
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
class SyntheticPersonRestContractIT {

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

    // --- helpers ---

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
