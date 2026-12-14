package com.teknuro.bridge.connector.syntheticperson;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingXPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.teknuro.bridge.testkit.GoldenFileRunner;
import com.teknuro.bridge.xml.SecureXml;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.ls.DOMImplementationLS;

/**
 * SYNTHETIC EXAMPLE – not derived from any real system.
 * SPEC §9.1 (first vertical slice): REST → mapping → SOAP (WireMock) → mapping → JSON, on a real port.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class SyntheticPersonE2EIT {

    private static final String NS = "urn:teknuro:example:synthetic-person:v1";
    private static final String SOAP_ACTION = "urn:teknuro:example:synthetic-person:v1#GetPerson";
    private static final String WSSE = "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-secext-1.0.xsd";
    private static final String USERNAME = "synthetic-user";
    /** Generated per run: no credential literal in the repo. */
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final String UUID_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    @DynamicPropertySource
    static void bridgeConfig(DynamicPropertyRegistry registry) {
        registry.add("bridge.connector.id", () -> "synthetic-person");
        registry.add("bridge.endpoints.person-service.url", () -> wm.baseUrl() + "/soap/person");
        registry.add("bridge.outbound.allowed-endpoints[0]", () -> wm.baseUrl() + "/soap/person");
        registry.add("bridge.ws-security.username", () -> USERNAME);
        registry.add("bridge.ws-security.password", () -> PASSWORD);
    }

    @LocalServerPort
    int port;

    private final GoldenFileRunner golden = new GoldenFileRunner(Path.of("src/test/resources/golden/get-person"));
    private final HttpClient http = HttpClient.newHttpClient();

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
    void getPersonReturnsTheGoldenJsonAndSendsTheGoldenSoapRequest() throws Exception {
        HttpResponse<String> response = get("/api/v1/persons/P000123", "corr-e2e-1");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(ct -> assertThat(ct).startsWith("application/json"));
        golden.assertJson("found/response.json", response.body());

        wm.verify(1, postRequestedFor(urlEqualTo("/soap/person"))
                .withHeader("SOAPAction", containing(SOAP_ACTION))
                .withHeader("X-Correlation-ID", equalTo("corr-e2e-1"))
                .withRequestBody(matchingXPath("//wsse:UsernameToken/wsse:Username[text()='" + USERNAME + "']").withXPathNamespace("wsse", WSSE)));
        golden.assertXml("found/soap-request.xml", sentPayload());
    }

    @Test
    void searchPersonsPostsTheGoldenSoapRequestAndReturnsTheGoldenJson() throws Exception {
        GoldenFileRunner search = new GoldenFileRunner(Path.of("src/test/resources/golden/search-persons"));
        wm.stubFor(post(urlEqualTo("/soap/person")).atPriority(1)
                .withHeader("SOAPAction", containing("#FindPersons"))
                .willReturn(aResponse().withHeader("Content-Type", "text/xml; charset=UTF-8")
                        .withBody("<soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\"><soap:Body>"
                                + search.read("found/soap-response.xml").replaceFirst("(?s)<\\?xml.*?\\?>", "")
                                + "</soap:Body></soap:Envelope>")));

        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/persons/search"))
                .header("Content-Type", "application/json").header("X-Correlation-ID", "corr-e2e-search")
                .POST(HttpRequest.BodyPublishers.ofString("{\"familyName\":\"Example\",\"dateOfBirth\":\"1990-01-31\"}")).build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        search.assertJson("found/response.json", response.body());
        wm.verify(1, postRequestedFor(urlEqualTo("/soap/person"))
                .withHeader("SOAPAction", containing("urn:teknuro:example:synthetic-person:v1#FindPersons"))
                .withHeader("X-Correlation-ID", equalTo("corr-e2e-search")));
        search.assertXml("found/soap-request.xml", sentPayload());
    }

    @Test
    void validInboundCorrelationIdIsEchoedAndSentUpstream() throws Exception {
        HttpResponse<String> response = get("/api/v1/persons/P000123", "abc.DEF_123-x");

        assertThat(response.headers().firstValue("X-Correlation-ID")).hasValue("abc.DEF_123-x");
        wm.verify(postRequestedFor(urlEqualTo("/soap/person")).withHeader("X-Correlation-ID", equalTo("abc.DEF_123-x")));
    }

    @Test
    void absentOrInvalidCorrelationIdIsReplacedWithAUuid() throws Exception {
        for (String inbound : new String[] {null, "bad id with spaces", "x".repeat(65)}) {
            wm.resetRequests();
            HttpResponse<String> response = get("/api/v1/persons/P000123", inbound);

            String id = response.headers().firstValue("X-Correlation-ID").orElseThrow();
            assertThat(id).matches(UUID_PATTERN);
            wm.verify(postRequestedFor(urlEqualTo("/soap/person")).withHeader("X-Correlation-ID", equalTo(id)));
        }
    }

    @Test
    void onlyTheConnectorsOwnRouteIsServed() throws Exception {
        assertThat(get("/api/v1/persons", null).statusCode()).isEqualTo(404);
        assertThat(get("/soap/person", null).statusCode()).isEqualTo(404);
        assertThat(wm.getAllServeEvents()).isEmpty();
    }

    // --- helpers ---

    private HttpResponse<String> get(String path, String correlationId) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET();
        if (correlationId != null) request.header("X-Correlation-ID", correlationId);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** The SOAP body payload WireMock received, serialised for the C14N compare. */
    private static String sentPayload() throws Exception {
        String envelope = wm.getAllServeEvents().getFirst().getRequest().getBodyAsString();
        Document doc = SecureXml.parse(new ByteArrayInputStream(envelope.getBytes(StandardCharsets.UTF_8)));
        // the payload is the first element inside soap:Body (GetPersonRequest, FindPersonsRequest, ...)
        org.w3c.dom.Node payload = doc.getElementsByTagNameNS("http://schemas.xmlsoap.org/soap/envelope/", "Body").item(0).getFirstChild();
        while (!(payload instanceof Element)) payload = payload.getNextSibling();
        var serializer = ((DOMImplementationLS) doc.getImplementation()).createLSSerializer();
        serializer.getDomConfig().setParameter("xml-declaration", false);
        return serializer.writeToString(payload);
    }
}
