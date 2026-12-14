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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * SYNTHETIC EXAMPLE – not derived from any real system.
 * SPEC A5, §5.3, CONSTRAINTS C4 FaultMappingIT: a SOAP Fault whose detail element is listed in connector.yaml
 * {@code faults:} gets the configured status and type; any other fault is 502 upstream-fault. No body exposes
 * the faultstring or the fault detail.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class SyntheticPersonFaultMappingIT {

    private static final String OPENAPI = "/connector/synthetic-person/openapi.yaml";
    private static final String CANARY = "FaultCanary" + UUID.randomUUID().toString().replace("-", "");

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
    void reset() {
        wm.resetAll();
    }

    @Test
    void mappedPersonNotFoundFaultIsTheConfigured404(CapturedOutput output) throws Exception {
        stubFault("<detail>" + golden.read("not-found/soap-response.xml").replaceFirst("(?s)<\\?xml.*?\\?>", "") + "</detail>");

        HttpResponse<String> response = get("/api/v1/persons/P999999");

        assertThat(response.statusCode()).isEqualTo(404);
        assertProblem(response);
        ObjectNode body = (ObjectNode) json.readTree(response.body());
        assertThat(body.remove("correlationId").asString()).isEqualTo(response.headers().firstValue("X-Correlation-ID").orElseThrow());
        golden.assertJson("not-found/response.json", json.writeValueAsString(body));
        assertThat(wm.getAllServeEvents()).hasSize(1);
        assertThat(outcomes(output)).containsExactly("fault");
    }

    @Test
    void faultWithAnUnlistedDetailElementIsA502UpstreamFault() throws Exception {
        stubFault("<detail><x:SomethingElse xmlns:x=\"urn:teknuro:example:synthetic-person:v1\">" + CANARY + "</x:SomethingElse></detail>");

        HttpResponse<String> response = get("/api/v1/persons/P999999");

        assertThat(response.statusCode()).isEqualTo(502);
        assertProblem(response);
        assertThat(json.readTree(response.body()).path("type").asString()).isEqualTo("urn:teknuro:bridge:error:upstream-fault");
    }

    @Test
    void faultWithoutDetailIsA502UpstreamFault() throws Exception {
        stubFault("");

        HttpResponse<String> response = get("/api/v1/persons/P999999");

        assertThat(response.statusCode()).isEqualTo(502);
        assertProblem(response);
        assertThat(json.readTree(response.body()).path("type").asString()).isEqualTo("urn:teknuro:bridge:error:upstream-fault");
    }

    // --- helpers ---

    private void stubFault(String detail) {
        wm.stubFor(post(urlEqualTo("/soap/person")).willReturn(aResponse().withStatus(500)
                .withHeader("Content-Type", "text/xml; charset=UTF-8")
                .withBody("<soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\"><soap:Body><soap:Fault>"
                        + "<faultcode>soap:Client</faultcode><faultstring>" + CANARY + "</faultstring>" + detail
                        + "</soap:Fault></soap:Body></soap:Envelope>")));
    }

    private void assertProblem(HttpResponse<String> response) throws IOException {
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(ct -> assertThat(ct).startsWith("application/problem+json"));
        assertThat(schema("#/components/schemas/Problem").validate(response.body(), InputFormat.JSON)).isEmpty();
        assertThat(response.body()).doesNotContain(CANARY).doesNotContain("localhost");
    }

    private List<String> outcomes(CapturedOutput output) {
        return output.getAll().lines().filter(l -> l.startsWith("{")).map(json::readTree)
                .filter(n -> "request completed".equals(n.path("message").asString()))
                .map(n -> n.has("outcome") ? n.get("outcome").asString() : null).toList();
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    /** A schema from the published openapi.yaml, nothing fetched remotely. */
    private static Schema schema(String pointer) throws IOException {
        String doc;
        try (InputStream in = SyntheticPersonFaultMappingIT.class.getResourceAsStream(OPENAPI)) {
            doc = JsonMapper.builder().build().writeValueAsString(YAMLMapper.builder().build().readTree(in));
        }
        SchemaRegistry registry = SchemaRegistry.withDefaultDialect(Dialects.getOpenApi31(),
                b -> b.schemas(Map.of("urn:test:openapi", doc)).schemaLoader(l -> l.fetchRemoteResources(false)));
        return registry.getSchema(SchemaLocation.of("urn:test:openapi" + pointer));
    }
}
