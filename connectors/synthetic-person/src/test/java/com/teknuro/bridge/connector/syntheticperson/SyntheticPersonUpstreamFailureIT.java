package com.teknuro.bridge.connector.syntheticperson;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Dialects;
import com.teknuro.bridge.testkit.GoldenFileRunner;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * SYNTHETIC EXAMPLE – not derived from any real system.
 * SPEC A6, A9, CONSTRAINTS C4 UpstreamFailureIT: over real HTTP, each upstream failure becomes the right
 * problem+json within the time bound, with one upstream request and no retry, and a redirect is not followed.
 * Short timeouts come from a test-only copy of the bundle ({@link #FAST}); production has no override switch.
 */
@ExtendWith(OutputCaptureExtension.class)
class SyntheticPersonUpstreamFailureIT {

    /** The synthetic bundle with only {@code id} and timeouts changed: connect 500 ms, receive 1000 ms. */
    static final String FAST = "synthetic-person-fast";
    static final int CONNECT_MS = 500;
    static final int RECEIVE_MS = 1_000;

    static {
        writeFastBundle();
    }

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    static final GoldenFileRunner GOLDEN = new GoldenFileRunner(Path.of("src/test/resources/golden/get-person"));
    static final JsonMapper JSON = JsonMapper.builder().build();

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    @ActiveProfiles("test")
    class AgainstWireMock {

        @DynamicPropertySource
        static void bridgeConfig(DynamicPropertyRegistry registry) {
            properties(registry, () -> wm.baseUrl() + "/soap/person");
        }

        @LocalServerPort
        int port;

        @BeforeEach
        void reset() {
            wm.resetAll();
        }

        @Test
        void lateHeadersAreA504WithinTheReceiveTimeout(CapturedOutput output) throws Exception {
            wm.stubFor(post(urlEqualTo("/soap/person")).willReturn(found().withFixedDelay(3_000)));
            long start = System.nanoTime();

            HttpResponse<String> response = get(port);

            assertThat(millisSince(start)).isLessThan(RECEIVE_MS + 1_000);
            assertProblem(response, 504, "upstream-timeout", wm.getPort());
            assertOneUpstreamRequest();
            assertThat(outcomes(output)).containsExactly("timeout");
        }

        @Test
        void tricklingBodyIsA504WithinTheOverallDeadline(CapturedOutput output) throws Exception {
            // 10 chunks 400 ms apart: never 1 s of silence (no receive timeout), but 4 s in total, past 0.5 + 1 s.
            wm.stubFor(post(urlEqualTo("/soap/person")).willReturn(found().withChunkedDribbleDelay(10, 4_000)));
            long start = System.nanoTime();

            HttpResponse<String> response = get(port);

            assertThat(millisSince(start)).isLessThan(CONNECT_MS + RECEIVE_MS + 1_000);
            assertProblem(response, 504, "upstream-timeout", wm.getPort());
            assertOneUpstreamRequest();
            assertThat(outcomes(output)).containsExactly("timeout");
        }

        @Test
        void connectionResetIsA502Unavailable(CapturedOutput output) throws Exception {
            wm.stubFor(post(urlEqualTo("/soap/person")).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

            HttpResponse<String> response = get(port);

            assertProblem(response, 502, "upstream-unavailable", wm.getPort());
            assertOneUpstreamRequest();
            assertThat(outcomes(output)).containsExactly("unavailable");
        }

        @Test
        void emptyResponseIsA502Unavailable(CapturedOutput output) throws Exception {
            wm.stubFor(post(urlEqualTo("/soap/person")).willReturn(aResponse().withFault(Fault.EMPTY_RESPONSE)));

            HttpResponse<String> response = get(port);

            assertProblem(response, 502, "upstream-unavailable", wm.getPort());
            assertOneUpstreamRequest();
            assertThat(outcomes(output)).containsExactly("unavailable");
        }

        @Test
        void redirectIsNotFollowed() throws Exception {
            wm.stubFor(post(urlEqualTo("/soap/person")).willReturn(aResponse().withStatus(302)
                    .withHeader("Location", wm.baseUrl() + "/soap/elsewhere")));
            wm.stubFor(post(urlEqualTo("/soap/elsewhere")).willReturn(found()));

            HttpResponse<String> response = get(port);

            assertThat(response.statusCode()).isEqualTo(502);
            assertProblemBody(response, wm.getPort());
            assertOneUpstreamRequest(); // the 302 itself; nothing reached /soap/elsewhere
            assertThat(wm.getAllServeEvents()).allSatisfy(e -> assertThat(e.getRequest().getUrl()).isEqualTo("/soap/person"));
        }

        private void assertOneUpstreamRequest() throws InterruptedException {
            Thread.sleep(200); // a cancelled call is journaled when WireMock finishes it; no retry may follow
            assertThat(wm.getAllServeEvents()).hasSize(1);
        }
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    @ActiveProfiles("test")
    class AgainstAClosedPort {

        static final int CLOSED_PORT = closedPort();

        @DynamicPropertySource
        static void bridgeConfig(DynamicPropertyRegistry registry) {
            properties(registry, () -> "http://localhost:" + CLOSED_PORT + "/soap/person");
        }

        @LocalServerPort
        int port;

        @Test
        void connectionRefusedIsA502Unavailable(CapturedOutput output) throws Exception {
            HttpResponse<String> response = get(port);

            assertProblem(response, 502, "upstream-unavailable", CLOSED_PORT);
            assertThat(outcomes(output)).containsExactly("unavailable");
        }

        private static int closedPort() {
            try (ServerSocket s = new ServerSocket(0)) {
                return s.getLocalPort();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    // --- helpers ---

    static void properties(DynamicPropertyRegistry registry, java.util.function.Supplier<Object> url) {
        registry.add("bridge.connector.id", () -> FAST);
        registry.add("bridge.endpoints.person-service.url", url);
        registry.add("bridge.outbound.allowed-endpoints[0]", url);
        registry.add("bridge.ws-security.username", () -> "synthetic-user");
        registry.add("bridge.ws-security.password", () -> UUID.randomUUID().toString());
    }

    static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder found() {
        return aResponse().withHeader("Content-Type", "text/xml; charset=UTF-8")
                .withBody("<soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\"><soap:Body>"
                        + GOLDEN.read("found/soap-response.xml").replaceFirst("(?s)<\\?xml.*?\\?>", "")
                        + "</soap:Body></soap:Envelope>");
    }

    static HttpResponse<String> get(int port) throws Exception {
        return HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/persons/P000123")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    static void assertProblem(HttpResponse<String> response, int status, String type, int upstreamPort) throws IOException {
        assertThat(response.statusCode()).isEqualTo(status);
        assertProblemBody(response, upstreamPort);
        assertThat(JSON.readTree(response.body()).path("type").asString()).isEqualTo("urn:teknuro:bridge:error:" + type);
    }

    /** Problem schema, and no upstream host, URL or port (correlationId removed first: it is random hex). */
    static void assertProblemBody(HttpResponse<String> response, int upstreamPort) throws IOException {
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(ct -> assertThat(ct).startsWith("application/problem+json"));
        assertThat(schema("#/components/schemas/Problem").validate(response.body(), InputFormat.JSON)).isEmpty();
        ObjectNode body = (ObjectNode) JSON.readTree(response.body());
        body.remove("correlationId");
        assertThat(JSON.writeValueAsString(body)).doesNotContain("localhost").doesNotContain("127.0.0.1")
                .doesNotContain("/soap/").doesNotContain(String.valueOf(upstreamPort));
    }

    static List<String> outcomes(CapturedOutput output) {
        return output.getAll().lines().filter(l -> l.startsWith("{")).map(JSON::readTree)
                .filter(n -> "request completed".equals(n.path("message").asString()))
                .map(n -> n.path("outcome").asString()).toList();
    }

    static long millisSince(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    /** A schema from the published openapi.yaml, nothing fetched remotely. */
    static Schema schema(String pointer) throws IOException {
        String doc;
        try (InputStream in = SyntheticPersonUpstreamFailureIT.class.getResourceAsStream("/connector/synthetic-person/openapi.yaml")) {
            doc = JSON.writeValueAsString(YAMLMapper.builder().build().readTree(in));
        }
        SchemaRegistry registry = SchemaRegistry.withDefaultDialect(Dialects.getOpenApi31(),
                b -> b.schemas(Map.of("urn:test:openapi", doc)).schemaLoader(l -> l.fetchRemoteResources(false)));
        return registry.getSchema(SchemaLocation.of("urn:test:openapi" + pointer));
    }

    /** Copies the real bundle sources into target/test-classes/connector/synthetic-person-fast, rewriting id and timeouts. */
    private static void writeFastBundle() {
        try {
            Path source = Path.of("src/main/resources/connector/synthetic-person");
            Path target = Path.of(SyntheticPersonUpstreamFailureIT.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                    .resolve("connector").resolve(FAST);
            try (Stream<Path> files = Files.walk(source)) {
                for (Path f : files.toList()) {
                    Path t = target.resolve(source.relativize(f).toString());
                    if (Files.isDirectory(f)) Files.createDirectories(t);
                    else Files.copy(f, t, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
            Path manifest = target.resolve("connector.yaml");
            String original = Files.readString(manifest);
            String fast = original.replace("id: synthetic-person\n", "id: " + FAST + "\n")
                    .replace("timeouts: { connectMs: 2000, receiveMs: 10000 }",
                            "timeouts: { connectMs: " + CONNECT_MS + ", receiveMs: " + RECEIVE_MS + " }");
            if (fast.equals(original) || !fast.contains("id: " + FAST) || !fast.contains("receiveMs: " + RECEIVE_MS)) {
                throw new IllegalStateException("connector.yaml changed shape; update writeFastBundle");
            }
            Files.writeString(manifest, fast);
        } catch (IOException | java.net.URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }
}
