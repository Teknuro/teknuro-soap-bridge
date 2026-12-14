package com.teknuro.bridge.connector.syntheticperson;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.teknuro.bridge.testkit.GoldenFileRunner;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * SYNTHETIC EXAMPLE – not derived from any real system.
 * SPEC A12, ADR-0010: a {@code soap.call <operation>} child span under the server span, the
 * {@code bridge.soap.calls} timer and {@code bridge.connector.info} gauge on /actuator/prometheus, trace ids and
 * upstream time in the log line, and W3C {@code traceparent} to the upstream unless switched off (Q10). No span
 * attribute or metric tag carries a path value, payload or correlation id.
 */
@ExtendWith(OutputCaptureExtension.class)
class SyntheticPersonObservabilityIT {

    static final String PERSON_ID = "P" + (100_000 + (int) (Math.random() * 899_999));

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    static final GoldenFileRunner GOLDEN = new GoldenFileRunner(Path.of("src/test/resources/golden/get-person"));
    static final JsonMapper JSON = JsonMapper.builder().build();

    @BeforeEach
    void stubFound() {
        wm.stubFor(post(urlEqualTo("/soap/person")).willReturn(aResponse().withHeader("Content-Type", "text/xml; charset=UTF-8")
                .withBody("<soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\"><soap:Body>"
                        + GOLDEN.read("found/soap-response.xml").replaceFirst("(?s)<\\?xml.*?\\?>", "").replace("P000123", PERSON_ID)
                        + "</soap:Body></soap:Envelope>")));
    }

    /** Spans go to memory instead of OTLP; every trace is sampled so the test is deterministic. */
    @TestConfiguration
    static class InMemorySpans {
        @Bean
        InMemorySpanExporter inMemorySpanExporter() {
            return InMemorySpanExporter.create();
        }
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
            "management.server.port=0", "management.tracing.sampling.probability=1.0",
            "management.opentelemetry.tracing.export.schedule-delay=50ms"})
    @ActiveProfiles("test")
    @Import(InMemorySpans.class)
    class Defaults {

        @DynamicPropertySource
        static void config(DynamicPropertyRegistry r) {
            properties(r);
        }

        @LocalServerPort
        int port;

        @LocalManagementPort
        int managementPort;

        @Autowired
        InMemorySpanExporter spans;

        @Autowired
        ApplicationContext context;

        @Test
        void requestRecordsAServerSpanWithASoapCallChildAndNoPathValueOrPayload(CapturedOutput output) throws Exception {
            spans.reset();
            wm.resetRequests();
            assertThat(get(port, "/api/v1/persons/" + PERSON_ID, "obs-corr-1").statusCode()).isEqualTo(200);

            SpanData soap = awaitSoapSpanOfThisRequest();
            SpanData server = awaitSpan(s -> s.getTraceId().equals(soap.getTraceId()) && s.getSpanId().equals(soap.getParentSpanId()));
            assertThat(server.getKind()).isEqualTo(io.opentelemetry.api.trace.SpanKind.SERVER);
            for (SpanData s : List.of(soap, server)) {
                assertThat(s.getAttributes().asMap().toString()).doesNotContain(PERSON_ID).doesNotContain("obs-corr-1")
                        .doesNotContain("Ada").doesNotContain("Envelope");
            }

            JsonNode line = summaryLine(output);
            assertThat(field(line, "traceId")).isEqualTo(soap.getTraceId());
            assertThat(field(line, "spanId")).isEqualTo(server.getSpanId());
            assertThat(Long.parseLong(field(line, "upstreamDurationMs"))).isBetween(0L, Long.parseLong(field(line, "durationMs")));
        }

        @Test
        void traceparentOfTheSoapCallSpanReachesTheUpstream() throws Exception {
            spans.reset();
            wm.resetRequests();
            get(port, "/api/v1/persons/" + PERSON_ID, null);

            SpanData soap = awaitSoapSpanOfThisRequest();
            String traceparent = wm.getAllServeEvents().getFirst().getRequest().getHeader("traceparent");
            assertThat(traceparent).startsWith("00-" + soap.getTraceId() + "-" + soap.getSpanId() + "-");
            assertThat(Integer.parseInt(traceparent.substring(traceparent.length() - 2), 16) & 1).as("sampled flag").isEqualTo(1);
        }

        @Test
        void clientBaggageAndTracestateAreNeverForwardedUpstream() throws Exception {
            wm.resetRequests();
            HttpResponse<String> response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                            URI.create("http://localhost:" + port + "/api/v1/persons/" + PERSON_ID))
                    .header("traceparent", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01")
                    .header("tracestate", "vendor=clientCanaryState")
                    .header("baggage", "userId=clientCanaryBaggage").GET().build(), HttpResponse.BodyHandlers.ofString());

            assertThat(response.statusCode()).isEqualTo(200);
            var upstream = wm.getAllServeEvents().getFirst().getRequest();
            assertThat(upstream.getHeader("traceparent")).startsWith("00-0af7651916cd43dd8448eb211c80319c-"); // the caller's trace continues
            assertThat(upstream.containsHeader("tracestate")).isFalse();
            assertThat(upstream.containsHeader("baggage")).isFalse();
            assertThat(upstream.getHeaders().all().toString()).doesNotContain("clientCanary");
        }

        @Test
        void prometheusShowsTheSoapCallTimerAndConnectorInfoWithoutPathValuesOrCorrelationIds() throws Exception {
            get(port, "/api/v1/persons/" + PERSON_ID, "obs-corr-2");

            String metrics = get(managementPort, "/actuator/prometheus", null).body();

            assertThat(metrics).containsPattern("bridge_soap_calls_seconds_count\\{[^}]*connector=\"synthetic-person\"[^}]*operation=\"get-person\"[^}]*outcome=\"success\"[^}]*}");
            assertThat(metrics).containsPattern("bridge_connector_info\\{[^}]*connector=\"synthetic-person\"[^}]*synthetic=\"true\"[^}]*version=\"1.0.0\"[^}]*} 1");
            assertThat(metrics).doesNotContain(PERSON_ID).doesNotContain("obs-corr-2");
            assertThat(get(port, "/actuator/prometheus", null).statusCode()).isEqualTo(404);
        }

        @Test
        void failedCallIsCountedWithItsOutcome() throws Exception {
            wm.stubFor(post(urlEqualTo("/soap/person")).atPriority(1).willReturn(aResponse().withStatus(200)
                    .withHeader("Content-Type", "text/xml; charset=UTF-8").withBody("<not-soap")));
            get(port, "/api/v1/persons/" + PERSON_ID, null);

            assertThat(get(managementPort, "/actuator/prometheus", null).body())
                    .containsPattern("bridge_soap_calls_seconds_count\\{[^}]*outcome=\"invalid_response\"[^}]*}");
        }

        @Test
        void failedSoapCallSpanHasErrorStatusWithoutPayloadText() throws Exception {
            spans.reset();
            wm.resetRequests();
            wm.stubFor(post(urlEqualTo("/soap/person")).atPriority(1).willReturn(aResponse().withStatus(200)
                    .withHeader("Content-Type", "text/xml; charset=UTF-8").withBody("<not-soap>errorCanary</not-soap>")));

            assertThat(get(port, "/api/v1/persons/" + PERSON_ID, null).statusCode()).isEqualTo(502);

            SpanData soap = awaitSoapSpanOfThisRequest();
            assertThat(soap.getStatus().getStatusCode()).isEqualTo(io.opentelemetry.api.trace.StatusCode.ERROR);
            String everything = soap.getAttributes().asMap() + " " + soap.getEvents() + " " + soap.getStatus();
            assertThat(everything).doesNotContain("errorCanary").doesNotContain(PERSON_ID).doesNotContain("not-soap");
        }

        @Test
        void unsampledCallerTraceStaysUnsampled() throws Exception {
            // Q13 (a): the parent-based sampler honours the caller's decision, in both directions.
            spans.reset();
            wm.resetRequests();
            HttpResponse<String> response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                            URI.create("http://localhost:" + port + "/api/v1/persons/" + PERSON_ID))
                    .header("traceparent", "00-1af7651916cd43dd8448eb211c80319d-b7ad6b7169203332-00").GET().build(),
                    HttpResponse.BodyHandlers.ofString());

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(wm.getAllServeEvents().getFirst().getRequest().getHeader("traceparent"))
                    .startsWith("00-1af7651916cd43dd8448eb211c80319d-").endsWith("-00");
            Thread.sleep(500); // longer than the 50 ms export delay: an exported span would be here by now
            assertThat(spans.getFinishedSpanItems()).noneMatch(s -> s.getTraceId().equals("1af7651916cd43dd8448eb211c80319d"));
        }

        @Test
        void noOtlpMetricsPushUnlessConfigured() {
            assertThat(context.getBeansOfType(MeterRegistry.class).values())
                    .noneMatch(r -> r.getClass().getName().toLowerCase().contains("otlp"));
        }

        /**
         * The soap.call span of the request just made, found by the trace id in the traceparent WireMock received
         * (the batch exporter can deliver an earlier test's span late, so "the first soap.call span" is not enough).
         */
        private SpanData awaitSoapSpanOfThisRequest() throws InterruptedException {
            String traceId = wm.getAllServeEvents().getFirst().getRequest().getHeader("traceparent").split("-")[1];
            return awaitSpan(s -> s.getName().equals("soap.call get-person") && s.getTraceId().equals(traceId));
        }

        private SpanData awaitSpan(java.util.function.Predicate<SpanData> match) throws InterruptedException {
            for (int i = 0; i < 100; i++) {
                for (SpanData s : spans.getFinishedSpanItems()) if (match.test(s)) return s;
                Thread.sleep(50);
            }
            throw new AssertionError("span not exported: " + spans.getFinishedSpanItems().stream().map(SpanData::getName).toList());
        }
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
            "management.server.port=0", "management.tracing.sampling.probability=1.0", "bridge.tracing.propagate-upstream=false"})
    @ActiveProfiles("test")
    class PropagationOff {

        @DynamicPropertySource
        static void config(DynamicPropertyRegistry r) {
            properties(r);
        }

        @LocalServerPort
        int port;

        @Test
        void noTraceparentIsSentUpstream() throws Exception {
            wm.resetRequests();
            assertThat(get(port, "/api/v1/persons/" + PERSON_ID, null).statusCode()).isEqualTo(200);

            assertThat(wm.getAllServeEvents().getFirst().getRequest().containsHeader("traceparent")).isFalse();
        }
    }

    // --- helpers ---

    static void properties(DynamicPropertyRegistry r) {
        r.add("bridge.connector.id", () -> "synthetic-person");
        r.add("bridge.endpoints.person-service.url", () -> wm.baseUrl() + "/soap/person");
        r.add("bridge.outbound.allowed-endpoints[0]", () -> wm.baseUrl() + "/soap/person");
        r.add("bridge.ws-security.username", () -> "synthetic-user");
        r.add("bridge.ws-security.password", () -> UUID.randomUUID().toString());
    }

    static HttpResponse<String> get(int port, String path, String correlationId) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET();
        if (correlationId != null) b.header("X-Correlation-ID", correlationId);
        return HttpClient.newHttpClient().send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    static JsonNode summaryLine(CapturedOutput output) {
        List<JsonNode> lines = output.getAll().lines().filter(l -> l.startsWith("{")).map(JSON::readTree)
                .filter(n -> "request completed".equals(n.path("message").asString())).toList();
        assertThat(lines).hasSize(1);
        return lines.getFirst();
    }

    /** ECS output may nest dotted keys or keep them flat. */
    static String field(JsonNode line, String dotted) {
        JsonNode flat = line.get(dotted);
        if (flat != null) return flat.asString();
        JsonNode node = line;
        for (String part : dotted.split("\\.")) node = node.path(part);
        return node.isMissingNode() ? null : node.asString();
    }
}
