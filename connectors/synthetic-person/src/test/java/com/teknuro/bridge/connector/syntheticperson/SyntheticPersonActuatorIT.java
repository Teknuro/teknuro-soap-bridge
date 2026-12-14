package com.teknuro.bridge.connector.syntheticperson;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.teknuro.bridge.BridgeApplication;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * SYNTHETIC EXAMPLE – not derived from any real system.
 * SPEC §5.5, A12: liveness, readiness and info on the management port only, nothing else exposed, no upstream
 * call from a health check, and an invalid bundle never becomes ready (fail-fast: the context doesn't start, Q6).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "management.server.port=0")
@ActiveProfiles("test")
class SyntheticPersonActuatorIT {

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
    int apiPort;

    @LocalManagementPort
    int managementPort;

    private final HttpClient http = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void livenessAndReadinessAreUpOnTheManagementPortWithoutCallingTheUpstream() throws Exception {
        HttpResponse<String> liveness = get(managementPort, "/actuator/health/liveness");
        HttpResponse<String> readiness = get(managementPort, "/actuator/health/readiness");

        assertThat(liveness.statusCode()).isEqualTo(200);
        assertThat(json.readTree(liveness.body()).path("status").asString()).isEqualTo("UP");
        assertThat(readiness.statusCode()).isEqualTo(200);
        assertThat(json.readTree(readiness.body()).path("status").asString()).isEqualTo("UP");
        assertThat(wm.getAllServeEvents()).isEmpty();
    }

    @Test
    void actuatorIsNotServedOnTheApiPort() throws Exception {
        for (String path : new String[] {"/actuator/health", "/actuator/health/readiness", "/actuator/info"}) {
            assertThat(get(apiPort, path).statusCode()).as(path).isEqualTo(404);
        }
    }

    @Test
    void infoShowsRuntimeAndConnectorIdentity() throws Exception {
        HttpResponse<String> response = get(managementPort, "/actuator/info");

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode info = json.readTree(response.body());
        assertThat(info.path("connector").path("id").asString()).isEqualTo("synthetic-person");
        assertThat(info.path("connector").path("version").asString()).isEqualTo("1.0.0");
        assertThat(info.path("connector").path("synthetic").asBoolean()).isTrue();
        assertThat(info.path("runtime").path("version").asString()).matches("\\d+\\.\\d+\\.\\d+.*");
        assertThat(response.body()).doesNotContain(wm.baseUrl()).doesNotContain("person-service").doesNotContain("password");
    }

    @Test
    void sensitiveEndpointsAreNotExposedOnEitherPort() throws Exception {
        for (String path : new String[] {"/actuator/env", "/actuator/configprops", "/actuator/beans", "/actuator/heapdump",
                "/actuator/mappings", "/actuator/loggers", "/actuator/threaddump"}) {
            assertThat(get(managementPort, path).statusCode()).as("management " + path).isEqualTo(404);
            assertThat(get(apiPort, path).statusCode()).as("api " + path).isEqualTo(404);
        }
    }

    @Test
    void healthShowsNoComponentDetails() throws Exception {
        JsonNode health = json.readTree(get(managementPort, "/actuator/health").body());

        assertThat(health.path("status").asString()).isEqualTo("UP");
        assertThat(health.has("components")).isFalse();
    }

    @Test
    void invalidBundleNeverBecomesReadyBecauseTheContextDoesNotStart() {
        String broken = "synthetic-person-broken-xsd";
        FastBundle.edit(FastBundle.copyAs(broken), "xsd/person.xsd", x -> x.replace("<xs:element name=\"GetPersonRequest\">", "<xs:element>"));

        assertThatThrownBy(() -> new SpringApplicationBuilder(BridgeApplication.class).profiles("test").properties(
                        "server.port=0", "management.server.port=0",
                        "bridge.connector.id=" + broken,
                        "bridge.endpoints.person-service.url=" + wm.baseUrl() + "/soap/person",
                        "bridge.outbound.allowed-endpoints[0]=" + wm.baseUrl() + "/soap/person",
                        "bridge.ws-security.username=synthetic-user",
                        "bridge.ws-security.password=" + UUID.randomUUID())
                .run().close())
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .rootCause().hasMessageContaining("xsd/person.xsd");
    }

    private HttpResponse<String> get(int port, String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }
}
