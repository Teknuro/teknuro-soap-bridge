package com.teknuro.bridge.connector.syntheticperson;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.teknuro.bridge.testkit.GoldenFileRunner;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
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
import org.springframework.test.context.NestedTestConfiguration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * SYNTHETIC EXAMPLE – not derived from any real system.
 * SPEC §6, §9.1-6, A11, CONSTRAINTS C12: one structured summary line per request, and no payload, path
 * value, password or token anywhere in the captured stdout/stderr (every console appender, CXF via JUL
 * included), on the success, fault, timeout, invalid-request and invalid-response paths. The timeout case
 * runs in its own context on the {@link FastBundle} copy, so it takes 1 s, not 10.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class SyntheticPersonLogCanaryIT {

    /** Valid against the personId pattern, so the request reaches the SOAP call; unique enough to search for. */
    private static final String PATH_CANARY = "P" + (100_000 + (int) (Math.random() * 899_999));
    private static final String BODY_CANARY = "Canary" + UUID.randomUUID().toString().replace("-", "");
    private static final String PASSWORD = UUID.randomUUID().toString();

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    @DynamicPropertySource
    static void bridgeConfig(DynamicPropertyRegistry registry) {
        registry.add("bridge.connector.id", () -> "synthetic-person");
        registry.add("bridge.endpoints.person-service.url", () -> wm.baseUrl() + "/soap/person");
        registry.add("bridge.outbound.allowed-endpoints[0]", () -> wm.baseUrl() + "/soap/person");
        registry.add("bridge.ws-security.username", () -> "synthetic-user");
        registry.add("bridge.ws-security.password", () -> PASSWORD);
    }

    @LocalServerPort
    int port;

    private final GoldenFileRunner golden = new GoldenFileRunner(Path.of("src/test/resources/golden/get-person"));
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void successPathLogsOneSummaryLineAndNoCanary(CapturedOutput output) throws Exception {
        wm.stubFor(post(urlEqualTo("/soap/person")).willReturn(aResponse()
                .withHeader("Content-Type", "text/xml; charset=UTF-8")
                .withBody("<soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\"><soap:Body>"
                        + golden.read("found/soap-response.xml").replaceFirst("(?s)<\\?xml.*?\\?>", "")
                                .replace("P000123", PATH_CANARY).replace(">Ada<", ">" + BODY_CANARY + "<")
                        + "</soap:Body></soap:Envelope>")));

        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/persons/" + PATH_CANARY))
                        .header("X-Correlation-ID", "canary-corr-1").GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains(BODY_CANARY); // the canary really went through the pipeline

        String all = output.getAll();
        assertThat(all).doesNotContain(PATH_CANARY).doesNotContain(BODY_CANARY).doesNotContain(PASSWORD)
                .doesNotContain("UsernameToken").doesNotContain("wsse:").doesNotContain("Envelope");

        List<JsonNode> summaries = all.lines().filter(l -> l.startsWith("{")).map(json::readTree)
                .filter(n -> "request completed".equals(n.path("message").asString())).toList();
        assertThat(summaries).hasSize(1);
        JsonNode line = summaries.getFirst();
        assertThat(field(line, "log.level")).isEqualTo("INFO");
        assertThat(field(line, "correlationId")).isEqualTo("canary-corr-1");
        assertThat(field(line, "connector")).isEqualTo("synthetic-person");
        assertThat(field(line, "operation")).isEqualTo("get-person");
        assertThat(field(line, "http.method")).isEqualTo("GET");
        assertThat(field(line, "http.route")).isEqualTo("/api/v1/persons/{personId}");
        assertThat(field(line, "http.status")).isEqualTo("200");
        assertThat(field(line, "outcome")).isEqualTo("success");
        assertThat(field(line, "durationMs")).matches("\\d+");
    }

    @Test
    void faultPathLogsNeitherFaultstringNorDetail(CapturedOutput output) throws Exception {
        wm.stubFor(post(urlEqualTo("/soap/person")).willReturn(aResponse().withStatus(500)
                .withHeader("Content-Type", "text/xml; charset=UTF-8")
                .withBody("<soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\"><soap:Body><soap:Fault>"
                        + "<faultcode>soap:Client</faultcode><faultstring>" + BODY_CANARY + "</faultstring><detail>"
                        + golden.read("not-found/soap-response.xml").replaceFirst("(?s)<\\?xml.*?\\?>", "").replace("P999999", PATH_CANARY)
                        + "</detail></soap:Fault></soap:Body></soap:Envelope>")));

        assertThat(get("/api/v1/persons/" + PATH_CANARY).statusCode()).isEqualTo(404);
        assertNoCanaryAndOneSummary(output, "fault");
    }

    @Test
    void invalidRequestPathLogsNotTheRejectedValue(CapturedOutput output) throws Exception {
        String rejected = "x" + BODY_CANARY; // fails the personId pattern: this value itself must not be logged

        assertThat(get("/api/v1/persons/" + rejected).statusCode()).isEqualTo(400);
        assertThat(output.getAll()).doesNotContain(rejected).doesNotContain(BODY_CANARY);
        assertNoCanaryAndOneSummary(output, "invalid_request");
        assertThat(wm.getAllServeEvents()).isEmpty();
    }

    @Test
    void invalidResponsePathLogsNotTheOffendingValue(CapturedOutput output) throws Exception {
        // personId breaks the XSD pattern with the canary as its value: schema errors quote the value.
        wm.stubFor(post(urlEqualTo("/soap/person")).willReturn(aResponse()
                .withHeader("Content-Type", "text/xml; charset=UTF-8")
                .withBody("<soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\"><soap:Body>"
                        + golden.read("found/soap-response.xml").replaceFirst("(?s)<\\?xml.*?\\?>", "").replace("P000123", BODY_CANARY)
                        + "</soap:Body></soap:Envelope>")));

        assertThat(get("/api/v1/persons/" + PATH_CANARY).statusCode()).isEqualTo(502);
        assertNoCanaryAndOneSummary(output, "invalid_response");
    }

    /** Own context on the FastBundle copy (receive 1 s), so the timeout case stays fast. */
    @Nested
    @NestedTestConfiguration(NestedTestConfiguration.EnclosingConfiguration.OVERRIDE)
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    @ActiveProfiles("test")
    class OnShortTimeouts {

        static {
            FastBundle.write();
        }

        @DynamicPropertySource
        static void fastConfig(DynamicPropertyRegistry registry) {
            registry.add("bridge.connector.id", () -> FastBundle.ID);
            registry.add("bridge.endpoints.person-service.url", () -> wm.baseUrl() + "/soap/person");
            registry.add("bridge.outbound.allowed-endpoints[0]", () -> wm.baseUrl() + "/soap/person");
            registry.add("bridge.ws-security.username", () -> "synthetic-user");
            registry.add("bridge.ws-security.password", () -> PASSWORD);
        }

        @LocalServerPort
        int fastPort;

        @Test
        void timeoutPathLogsNoneOfTheSlowBody(CapturedOutput output) throws Exception {
            wm.stubFor(post(urlEqualTo("/soap/person")).willReturn(aResponse().withFixedDelay(3_000)
                    .withHeader("Content-Type", "text/xml; charset=UTF-8")
                    .withBody("<soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\"><soap:Body>"
                            + golden.read("found/soap-response.xml").replaceFirst("(?s)<\\?xml.*?\\?>", "").replace(">Ada<", ">" + BODY_CANARY + "<")
                            + "</soap:Body></soap:Envelope>")));

            assertThat(get(fastPort, "/api/v1/persons/" + PATH_CANARY).statusCode()).isEqualTo(504);
            assertNoCanaryAndOneSummary(output, "timeout");
        }
    }

    // --- helpers ---

    @org.junit.jupiter.api.BeforeEach
    void reset() {
        wm.resetAll();
    }

    private HttpResponse<String> get(String path) throws Exception {
        return get(port, path);
    }

    private static HttpResponse<String> get(int port, String path) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    /** No canary, password or WS-Security/SOAP text anywhere in stdout/stderr, and exactly one summary line with this outcome. */
    private void assertNoCanaryAndOneSummary(CapturedOutput output, String outcome) {
        String all = output.getAll();
        assertThat(all).doesNotContain(PATH_CANARY).doesNotContain(BODY_CANARY).doesNotContain(PASSWORD)
                .doesNotContain("UsernameToken").doesNotContain("wsse:").doesNotContain("Envelope");
        List<JsonNode> summaries = all.lines().filter(l -> l.startsWith("{")).map(json::readTree)
                .filter(n -> "request completed".equals(n.path("message").asString())).toList();
        assertThat(summaries).hasSize(1);
        assertThat(field(summaries.getFirst(), "outcome")).isEqualTo(outcome);
    }

    /** ECS output may nest dotted keys ({@code http.route} → {@code http: {route}}) or keep them flat. */
    private static String field(JsonNode line, String dotted) {
        JsonNode flat = line.get(dotted);
        if (flat != null) return flat.asString();
        JsonNode node = line;
        for (String part : dotted.split("\\.")) node = node.path(part);
        return node.isMissingNode() ? null : node.asString();
    }
}
