package com.teknuro.bridge.connector.syntheticperson;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.teknuro.bridge.testkit.GoldenFileRunner;
import com.teknuro.bridge.testkit.TestCertificates;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.json.JsonMapper;

/**
 * SYNTHETIC EXAMPLE – not derived from any real system.
 * SPEC A10, §7.4: TLS to the upstream with a configured truststore, hostname verification on, and mTLS with an
 * optional client keystore. Key material is made at test time with keytool ({@link TestCertificates}); none is
 * committed. Each case is its own context because the endpoint and stores are deployment config.
 */
@ExtendWith(OutputCaptureExtension.class)
class SyntheticPersonTlsIT {

    static final Path DIR = TestCertificates.tempDir();
    static final TestCertificates.Store GOOD = TestCertificates.selfSigned(DIR, "good", "dns:localhost", "ip:127.0.0.1");
    static final TestCertificates.Store UNTRUSTED = TestCertificates.selfSigned(DIR, "untrusted", "dns:localhost", "ip:127.0.0.1");
    static final TestCertificates.Store WRONG_HOST = TestCertificates.selfSigned(DIR, "wronghost", "dns:wrong.example.invalid");
    static final TestCertificates.Store CLIENT = TestCertificates.selfSigned(DIR, "client", "dns:client.example.invalid");
    /** What the bridge trusts: GOOD and WRONG_HOST (so the wrong-host case fails on the name, not on trust). */
    static final TestCertificates.Store BRIDGE_TRUST = TestCertificates.trustStore(DIR, "bridge-trust", GOOD, WRONG_HOST);
    static final TestCertificates.Store SERVER_TRUSTS_CLIENT = TestCertificates.trustStore(DIR, "server-trust", CLIENT);

    @RegisterExtension
    static WireMockExtension good = server(https(GOOD));
    @RegisterExtension
    static WireMockExtension untrusted = server(https(UNTRUSTED));
    @RegisterExtension
    static WireMockExtension wrongHost = server(https(WRONG_HOST));
    @RegisterExtension
    static WireMockExtension mtls = server(https(GOOD).needClientAuth(true)
            .trustStorePath(SERVER_TRUSTS_CLIENT.path().toString()).trustStorePassword(SERVER_TRUSTS_CLIENT.password()).trustStoreType("PKCS12"));

    static final GoldenFileRunner GOLDEN = new GoldenFileRunner(Path.of("src/test/resources/golden/get-person"));

    @BeforeEach // WireMockExtension resets stubs before every test
    void stubFound() {
        String envelope = "<soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\"><soap:Body>"
                + GOLDEN.read("found/soap-response.xml").replaceFirst("(?s)<\\?xml.*?\\?>", "") + "</soap:Body></soap:Envelope>";
        for (WireMockExtension wm : new WireMockExtension[] {good, untrusted, wrongHost, mtls}) {
            wm.stubFor(post(urlEqualTo("/soap/person")).willReturn(aResponse().withHeader("Content-Type", "text/xml; charset=UTF-8").withBody(envelope)));
        }
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    @ActiveProfiles("test")
    class TrustedServer {
        @DynamicPropertySource
        static void config(DynamicPropertyRegistry r) {
            properties(r, good, false);
        }

        @LocalServerPort
        int port;

        @Test
        void trustedCertificateIs200(CapturedOutput output) throws Exception {
            assertThat(get(port).statusCode()).isEqualTo(200);
            assertNoPasswordIn(output.getAll());
        }
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    @ActiveProfiles("test")
    class UntrustedServer {
        @DynamicPropertySource
        static void config(DynamicPropertyRegistry r) {
            properties(r, untrusted, false);
        }

        @LocalServerPort
        int port;

        @Test
        void untrustedCertificateIs502Unavailable(CapturedOutput output) throws Exception {
            HttpResponse<String> response = get(port);

            assertThat(response.statusCode()).isEqualTo(502);
            assertThat(JsonMapper.builder().build().readTree(response.body()).path("type").asString())
                    .isEqualTo("urn:teknuro:bridge:error:upstream-unavailable");
            assertNoPasswordIn(output.getAll() + response.body());
            assertThat(untrusted.getAllServeEvents()).isEmpty(); // refused in the handshake, not by an HTTP error
        }
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    @ActiveProfiles("test")
    class WrongHostname {
        @DynamicPropertySource
        static void config(DynamicPropertyRegistry r) {
            properties(r, wrongHost, false);
        }

        @LocalServerPort
        int port;

        @Test
        void trustedCertificateForAnotherHostIs502() throws Exception {
            HttpResponse<String> response = get(port);

            assertThat(response.statusCode()).isEqualTo(502);
            assertThat(wrongHost.getAllServeEvents()).isEmpty(); // the handshake failed: no SOAP request reached it
        }
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    @ActiveProfiles("test")
    class MutualTlsWithClientCertificate {
        @DynamicPropertySource
        static void config(DynamicPropertyRegistry r) {
            properties(r, mtls, true);
        }

        @LocalServerPort
        int port;

        @Test
        void clientCertificateIsPresentedAnd200(CapturedOutput output) throws Exception {
            assertThat(get(port).statusCode()).isEqualTo(200);
            assertNoPasswordIn(output.getAll());
        }
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    @ActiveProfiles("test")
    class MutualTlsWithoutClientCertificate {
        @DynamicPropertySource
        static void config(DynamicPropertyRegistry r) {
            properties(r, mtls, false);
        }

        @LocalServerPort
        int port;

        @Test
        void serverRequiringAClientCertificateIs502() throws Exception {
            assertThat(get(port).statusCode()).isEqualTo(502);
            assertThat(mtls.getAllServeEvents()).isEmpty(); // refused in the handshake
        }
    }

    // --- helpers ---

    static WireMockConfiguration https(TestCertificates.Store keystore) {
        return wireMockConfig().httpDisabled(true).dynamicHttpsPort()
                .keystorePath(keystore.path().toString()).keystorePassword(keystore.password())
                .keyManagerPassword(keystore.password()).keystoreType("PKCS12");
    }

    static WireMockExtension server(WireMockConfiguration config) {
        return WireMockExtension.newInstance().options(config).build();
    }

    static void properties(DynamicPropertyRegistry r, WireMockExtension server, boolean clientCertificate) {
        String url = "https://localhost:" + server.getHttpsPort() + "/soap/person";
        r.add("bridge.connector.id", () -> "synthetic-person");
        r.add("bridge.endpoints.person-service.url", () -> url);
        r.add("bridge.outbound.allowed-endpoints[0]", () -> url);
        r.add("bridge.ws-security.username", () -> "synthetic-user");
        r.add("bridge.ws-security.password", () -> UUID.randomUUID().toString());
        r.add("bridge.tls.truststore.path", () -> BRIDGE_TRUST.path().toString());
        r.add("bridge.tls.truststore.password", BRIDGE_TRUST::password);
        if (clientCertificate) {
            r.add("bridge.tls.keystore.path", () -> CLIENT.path().toString());
            r.add("bridge.tls.keystore.password", CLIENT::password);
        }
    }

    static HttpResponse<String> get(int port) throws Exception {
        return HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/persons/P000123")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    /** The keystore and truststore passwords are canaries: never in logs or problem bodies. */
    static void assertNoPasswordIn(String text) {
        assertThat(text).doesNotContain(BRIDGE_TRUST.password()).doesNotContain(CLIENT.password());
    }
}
