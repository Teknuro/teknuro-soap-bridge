package com.teknuro.bridge.http;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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

/**
 * SPEC §7.2, A8: JSON request bodies on a POST operation (fixture test-body-bundle). Over the 256 KiB limit is
 * 413, a non-JSON body 415, depth over 32 / strings over 64 KiB / schema violations 400. None reaches SOAP,
 * and no 400 body echoes a value.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class RequestBodyIT {

    private static final int LIMIT = 256 * 1024;

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    @DynamicPropertySource
    static void bridgeConfig(DynamicPropertyRegistry registry) {
        registry.add("bridge.connector.id", () -> "test-body-bundle");
        registry.add("bridge.endpoints.test-service.url", () -> wm.baseUrl() + "/soap/things");
        registry.add("bridge.outbound.allowed-endpoints[0]", () -> wm.baseUrl() + "/soap/things");
    }

    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    @BeforeEach
    void stub() {
        wm.resetAll();
        wm.stubFor(post(urlEqualTo("/soap/things")).willReturn(aResponse().withHeader("Content-Type", "text/xml; charset=UTF-8")
                .withBody("<soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\"><soap:Body>"
                        + "<t:SearchThingsResponse xmlns:t=\"urn:teknuro:test\">ok</t:SearchThingsResponse></soap:Body></soap:Envelope>")));
    }

    @Test
    void validBodyIsMappedIntoTheSoapRequest() throws Exception {
        HttpResponse<String> response = send("application/json", "{\"name\":\"widget\"}");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(wm.getAllServeEvents()).singleElement()
                .satisfies(e -> assertThat(e.getRequest().getBodyAsString()).contains(">widget</"));
    }

    /** T24: SOAP payloads above CXF's 4096-byte chunking threshold used to fail with EOFException → 502. */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {5_000, 60_000})
    void soapPayloadOver4KiBReachesTheUpstreamWhole(int length) throws Exception {
        String value = "v".repeat(length);

        HttpResponse<String> response = send("application/json", "{\"name\":\"" + value + "\"}");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(wm.getAllServeEvents()).singleElement()
                .satisfies(e -> assertThat(e.getRequest().getBodyAsString()).contains(">" + value + "</"));
    }

    @Test
    void jsonWithCharsetIsAccepted() throws Exception {
        assertThat(send("application/json; charset=UTF-8", "{\"name\":\"widget\"}").statusCode()).isEqualTo(200);
    }

    @Test
    void bodyOverTheLimitWithContentLengthIs413() throws Exception {
        HttpResponse<String> response = send("application/json", "{\"name\":\"" + "a".repeat(LIMIT) + "\"}");

        assertProblem(response, 413, "payload-too-large");
    }

    @Test
    void chunkedBodyOverTheLimitIs413() throws Exception {
        byte[] body = ("{\"name\":\"" + "a".repeat(LIMIT) + "\"}").getBytes();
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(uri()).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body))).build(), HttpResponse.BodyHandlers.ofString());

        assertProblem(response, 413, "payload-too-large");
    }

    @Test
    void bodyExactlyAtTheLimitIsNot413() throws Exception {
        String prefix = "{\"name\":\"", suffix = "\"}";
        HttpResponse<String> response = send("application/json", prefix + "a".repeat(LIMIT - prefix.length() - suffix.length()) + suffix);

        assertThat(response.statusCode()).isEqualTo(400); // read in full, then refused by the 64 KiB string limit
    }

    @Test
    void nonJsonContentTypeIs415() throws Exception {
        assertProblem(send("text/plain", "{\"name\":\"widget\"}"), 415, "unsupported-media-type");
    }

    @Test
    void nestingDeeperThan32Is400() throws Exception {
        String deep = "[".repeat(32) + "]".repeat(32); // root object + 32 arrays = depth 33, one past the limit

        assertProblem(send("application/json", "{\"name\":\"w\",\"nested\":" + deep + "}"), 400, "invalid-request");
        assertThat(rule(send("application/json", "{\"name\":\"w\",\"nested\":" + deep + "}"))).isEqualTo("limits");
    }

    @Test
    void nestingOfExactly32IsAccepted() throws Exception {
        String deep = "[".repeat(31) + "]".repeat(31); // root object + 31 arrays = depth 32, the limit

        assertThat(send("application/json", "{\"name\":\"w\",\"nested\":" + deep + "}").statusCode()).isEqualTo(200);
    }

    // The long strings go in `nested` (schema: any) so the SOAP request stays small: these test the parser limit only.
    @Test
    void stringOfExactly64KiBIsAccepted() throws Exception {
        String body = "{\"name\":\"w\",\"nested\":\"" + "c".repeat(64 * 1024) + "\"}";

        assertThat(send("application/json", body).statusCode()).isEqualTo(200);
    }

    @Test
    void stringOneOver64KiBIs400Limits() throws Exception {
        HttpResponse<String> response = send("application/json", "{\"name\":\"w\",\"nested\":\"" + "c".repeat(64 * 1024 + 1) + "\"}");

        assertProblem(response, 400, "invalid-request");
        assertThat(rule(response)).isEqualTo("limits");
    }

    @Test
    void stringLongerThan64KiBIs400WithoutEchoingIt() throws Exception {
        String canary = "LongCanary" + "b".repeat(64 * 1024);

        HttpResponse<String> response = send("application/json", "{\"name\":\"" + canary + "\"}");

        assertProblem(response, 400, "invalid-request");
        assertThat(response.body()).doesNotContain("LongCanary");
    }

    @Test
    void unknownPropertyIs400AdditionalPropertiesWithoutEchoingItsName() throws Exception {
        HttpResponse<String> response = send("application/json", "{\"name\":\"w\",\"secretKey42\":\"secretValue42\"}");

        assertProblem(response, 400, "invalid-request");
        assertThat(json.readTree(response.body()).path("errors").get(0).path("rule").asString()).isEqualTo("additionalProperties");
        assertThat(response.body()).doesNotContain("secretKey42").doesNotContain("secretValue42");
    }

    @Test
    void wrongTypeIs400NamingTheField() throws Exception {
        HttpResponse<String> response = send("application/json", "{\"name\":424242}");

        assertProblem(response, 400, "invalid-request");
        JsonNode error = json.readTree(response.body()).path("errors").get(0);
        assertThat(error.path("path").asString()).isEqualTo("body.name");
        assertThat(error.path("rule").asString()).isEqualTo("type");
        assertThat(response.body()).doesNotContain("424242");
    }

    @Test
    void malformedJsonIs400() throws Exception {
        HttpResponse<String> response = send("application/json", "{\"name\": \"malformedCanary");

        assertProblem(response, 400, "invalid-request");
        assertThat(response.body()).doesNotContain("malformedCanary");
    }

    @Test
    void missingBodyIs400Required() throws Exception {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(uri()).POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());

        assertProblem(response, 400, "invalid-request");
        assertThat(json.readTree(response.body()).path("errors").get(0).path("rule").asString()).isEqualTo("required");
    }

    // --- helpers ---

    private String rule(HttpResponse<String> response) {
        return json.readTree(response.body()).path("errors").get(0).path("rule").asString();
    }

    private URI uri() {
        return URI.create("http://localhost:" + port + "/api/v1/things/search");
    }

    private HttpResponse<String> send(String contentType, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(uri()).header("Content-Type", contentType)
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    /** problem+json with this status and type, the correlation id, and no SOAP call. */
    private void assertProblem(HttpResponse<String> response, int status, String type) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(ct -> assertThat(ct).startsWith("application/problem+json"));
        JsonNode problem = json.readTree(response.body());
        assertThat(problem.path("type").asString()).isEqualTo("urn:teknuro:bridge:error:" + type);
        assertThat(problem.path("status").asInt()).isEqualTo(status);
        assertThat(problem.path("correlationId").asString()).isEqualTo(response.headers().firstValue("X-Correlation-ID").orElseThrow());
        assertThat(wm.getAllServeEvents()).isEmpty();
    }
}
