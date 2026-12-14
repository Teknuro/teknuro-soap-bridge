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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.teknuro.bridge.connector.BridgeProperties;
import com.teknuro.bridge.connector.ConnectorBundle;
import com.teknuro.bridge.connector.ConnectorBundleLoader;
import com.teknuro.bridge.connector.ConnectorManifest;
import com.teknuro.bridge.mapping.MappingException;
import com.teknuro.bridge.soap.SoapInvoker;
import com.teknuro.bridge.soap.UpstreamException;
import com.teknuro.bridge.soap.WsSecurityCredentials;
import com.teknuro.bridge.testkit.GoldenFileRunner;
import com.teknuro.bridge.testkit.XmlAttack;
import com.teknuro.bridge.xml.SecureXml;
import java.io.ByteArrayInputStream;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import javax.xml.namespace.QName;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * SYNTHETIC EXAMPLE – not derived from any real system.
 * SPEC A4 / C8, ADR-0002, ADR-0009: SoapInvoker against WireMock with the synthetic WSDL and XSD.
 */
class SyntheticPersonSoapContractIT {

    private static final String NS = "urn:teknuro:example:synthetic-person:v1";
    private static final String SOAP_ACTION = "urn:teknuro:example:synthetic-person:v1#GetPerson";
    private static final String WSSE = "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-secext-1.0.xsd";
    private static final String WSU = "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-utility-1.0.xsd";
    private static final String PASSWORD_TEXT =
            "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-username-token-profile-1.0#PasswordText";
    private static final String USERNAME = "synthetic-user";
    /** Generated per run: no credential literal in the repo. */
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final String CANARY = "CANARY-" + UUID.randomUUID();

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    private final GoldenFileRunner golden = new GoldenFileRunner(Path.of("src/test/resources/golden/get-person"));
    private final List<SoapInvoker> invokers = new ArrayList<>();

    @AfterEach
    void closeInvokers() {
        invokers.forEach(SoapInvoker::close);
    }

    @Test
    void foundSendsValidPayloadWithUsernameTokenSoapActionAndCorrelationIdAndReturnsValidatedResponse() throws Exception {
        stub(200, envelope(golden.read("found/soap-response.xml")));

        Document response = invoker(2_000, 10_000).invoke("get-person", golden.read("found/soap-request.xml"), "corr-123");

        assertThat(response.getDocumentElement().getLocalName()).isEqualTo("GetPersonResponse");
        assertThat(response.getDocumentElement().getNamespaceURI()).isEqualTo(NS);
        wm.verify(1, postRequestedFor(urlEqualTo("/soap/person"))
                .withHeader("SOAPAction", containing(SOAP_ACTION))
                .withHeader("X-Correlation-ID", equalTo("corr-123"))
                .withRequestBody(matchingXPath("//wsse:UsernameToken/wsse:Username[text()='" + USERNAME + "']").withXPathNamespace("wsse", WSSE))
                .withRequestBody(matchingXPath("//wsse:UsernameToken/wsse:Password[@Type='" + PASSWORD_TEXT + "']").withXPathNamespace("wsse", WSSE))
                .withRequestBody(matchingXPath("//wsu:Timestamp/wsu:Created").withXPathNamespace("wsu", WSU)));
        Document sent = parse(wm.getAllServeEvents().getFirst().getRequest().getBodyAsString());
        Element payload = (Element) sent.getElementsByTagNameNS(NS, "GetPersonRequest").item(0);
        SecureXml.validate(SecureXml.schema(bundle().root().toURI().resolve("xsd/person.xsd").toURL()), payload);
    }

    @Test
    void concurrentCallsOnTheSharedDispatchEachSendTheirOwnCorrelationId() throws Exception {
        wm.stubFor(post(urlEqualTo("/soap/person")).willReturn(aResponse().withFixedDelay(300)
                .withHeader("Content-Type", "text/xml; charset=UTF-8").withBody(envelope(golden.read("found/soap-response.xml")))));
        SoapInvoker invoker = invoker(2_000, 10_000);
        String request = golden.read("found/soap-request.xml");
        int threads = 8;
        var start = new java.util.concurrent.CountDownLatch(1);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        try {
            List<java.util.concurrent.Future<Document>> calls = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                String id = "corr-" + i;
                calls.add(pool.submit(() -> {
                    start.await();
                    return invoker.invoke("get-person", request.replace("P000123", "P00000" + id.charAt(5)), id);
                }));
            }
            start.countDown();
            for (var call : calls) assertThat(call.get()).isNotNull();
        } finally {
            pool.shutdownNow();
        }

        var received = wm.findAll(postRequestedFor(urlEqualTo("/soap/person")));
        assertThat(received).hasSize(threads);
        for (var r : received) {
            String digit = r.getBodyAsString().replaceAll("(?s).*<p:personId>P00000(\\d)</p:personId>.*", "$1");
            assertThat(r.getHeader("X-Correlation-ID")).isEqualTo("corr-" + digit);
        }
    }

    @Test
    void schemaInvalidResponseIsInvalidResponseWithoutPayloadText() {
        stub(200, envelope(golden.read("found/soap-response.xml").replace("P000123", CANARY)));

        assertThatThrownBy(() -> invoker(2_000, 10_000).invoke("get-person", golden.read("found/soap-request.xml"), "c"))
                .isInstanceOfSatisfying(UpstreamException.InvalidResponse.class,
                        e -> assertThat(e.reason()).isEqualTo(UpstreamException.InvalidResponse.Reason.SCHEMA))
                .hasNoCause()
                .message().doesNotContain(CANARY);
    }

    @Test
    void responseDeeperThanTheStaxLimitIsRejectedByCxf() {
        // Envelope + Body + 64 nested = 66 levels: over SPEC §7.1's 64, under CXF's default of 100.
        stub(200, envelope(XmlAttack.nested(XmlAttack.MAX_DEPTH)));

        assertThatThrownBy(() -> invoker(2_000, 10_000).invoke("get-person", golden.read("found/soap-request.xml"), "c"))
                .isInstanceOfSatisfying(UpstreamException.InvalidResponse.class,
                        e -> assertThat(e.reason()).isEqualTo(UpstreamException.InvalidResponse.Reason.UNSAFE_OR_MALFORMED));
    }

    @Test
    void soapFaultIsAnUpstreamFaultCarryingOnlyTheDetailElement() {
        stub(500, "<soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\"><soap:Body><soap:Fault>"
                + "<faultcode>soap:Client</faultcode><faultstring>" + CANARY + "</faultstring>"
                + "<detail>" + golden.read("not-found/soap-response.xml").replaceFirst("(?s)<\\?xml.*?\\?>", "") + "</detail>"
                + "</soap:Fault></soap:Body></soap:Envelope>");

        assertThatThrownBy(() -> invoker(2_000, 10_000).invoke("get-person", golden.read("not-found/soap-request.xml"), "c"))
                .isInstanceOfSatisfying(UpstreamException.Fault.class,
                        e -> assertThat(e.detailElement()).isEqualTo(new QName(NS, "PersonNotFound")))
                .message().doesNotContain(CANARY);
    }

    @Test
    void lateHeadersHitTheReceiveTimeout() {
        wm.stubFor(post(urlEqualTo("/soap/person")).willReturn(aResponse().withFixedDelay(3_000)
                .withHeader("Content-Type", "text/xml; charset=UTF-8").withBody(envelope(golden.read("found/soap-response.xml")))));
        SoapInvoker invoker = invoker(500, 1_000);
        long start = System.nanoTime();

        assertThatThrownBy(() -> invoker.invoke("get-person", golden.read("found/soap-request.xml"), "c"))
                .isInstanceOf(UpstreamException.Timeout.class);
        assertThat(millisSince(start)).isLessThan(2_000);
    }

    @Test
    void tricklingUpstreamHitsTheOverallDeadlineAndTheConnectionIsReleased() {
        // 10 chunks 400 ms apart: never 1 s of silence (no receive timeout), but 4 s in total, past 0.5 + 1 s.
        wm.stubFor(post(urlEqualTo("/soap/person")).willReturn(aResponse().withChunkedDribbleDelay(10, 4_000)
                .withHeader("Content-Type", "text/xml; charset=UTF-8").withBody(envelope(golden.read("found/soap-response.xml")))));
        SoapInvoker invoker = invoker(500, 1_000);
        long start = System.nanoTime();

        assertThatThrownBy(() -> invoker.invoke("get-person", golden.read("found/soap-request.xml"), "c"))
                .isInstanceOf(UpstreamException.Timeout.class);
        assertThat(millisSince(start)).isLessThan(1_500 + 1_000);
        assertThat(wm.getAllServeEvents()).hasSize(1);

        wm.resetAll();
        stub(200, envelope(golden.read("found/soap-response.xml")));
        assertThat(invoker.invoke("get-person", golden.read("found/soap-request.xml"), "c")).isNotNull();
        assertThat(wm.getAllServeEvents()).hasSize(1);
    }

    @Test
    void connectionRefusedIsUnavailableAndThePasswordNeverShows() throws Exception {
        int closedPort;
        try (ServerSocket s = new ServerSocket(0)) {
            closedPort = s.getLocalPort();
        }
        SoapInvoker invoker = invoker(URI.create("http://localhost:" + closedPort + "/soap/person"), 500, 1_000);

        assertThatThrownBy(() -> invoker.invoke("get-person", golden.read("found/soap-request.xml"), "c"))
                .isInstanceOf(UpstreamException.Unavailable.class)
                .satisfies(e -> assertThat(e.toString()).doesNotContain(PASSWORD))
                .message().doesNotContain(PASSWORD);
        assertThat(new WsSecurityCredentials(USERNAME, PASSWORD).toString()).doesNotContain(PASSWORD).contains(USERNAME);
        assertThat(invoker.toString()).doesNotContain(PASSWORD);
    }

    @Test
    void schemaInvalidOutboundPayloadIsRefusedBeforeSendingAndNeverReachesTheLogs() {
        stub(200, envelope(golden.read("found/soap-response.xml")));
        ListAppender<ILoggingEvent> logback = new ListAppender<>();
        logback.start();
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        root.addAppender(logback);
        List<String> jul = new ArrayList<>();
        Handler julHandler = new Handler() {
            @Override public void publish(LogRecord r) { jul.add(r.getMessage() + " " + r.getThrown()); }
            @Override public void flush() {}
            @Override public void close() {}
        };
        java.util.logging.Logger.getLogger("").addHandler(julHandler);
        String invalid = golden.read("found/soap-request.xml").replace("P000123", CANARY);
        Throwable thrown;
        try {
            thrown = catchThrowable(() -> invoker(2_000, 10_000).invoke("get-person", invalid, "c"));
        } finally {
            root.detachAppender(logback);
            java.util.logging.Logger.getLogger("").removeHandler(julHandler);
        }

        // Logs first: this is the T2 leak, and it must fail on its own, whatever was thrown.
        assertThat(logback.list)
                .extracting(e -> e.getFormattedMessage() + " " + (e.getThrowableProxy() == null ? "" : ThrowableProxyUtil.asString(e.getThrowableProxy())))
                .noneMatch(line -> line.contains(CANARY));
        assertThat(jul).noneMatch(line -> line.contains(CANARY));
        assertThat(thrown).isInstanceOf(MappingException.class).message().doesNotContain(CANARY);
        assertThat(wm.getAllServeEvents()).isEmpty();
    }

    // --- helpers ---

    private SoapInvoker invoker(int connectMs, int receiveMs) {
        return invoker(URI.create(wm.baseUrl() + "/soap/person"), connectMs, receiveMs);
    }

    /** The real synthetic bundle, with test timeouts and a WireMock endpoint. */
    private SoapInvoker invoker(URI endpoint, int connectMs, int receiveMs) {
        ConnectorBundle loaded = bundle(endpoint);
        ConnectorManifest m = loaded.manifest();
        var ops = m.operations().stream().map(op -> new ConnectorManifest.Operation(op.id(), op.http(), op.soapOperation(),
                op.soapAction(), op.request(), op.response(), op.faults(), new ConnectorManifest.Timeouts(connectMs, receiveMs))).toList();
        ConnectorBundle withTimeouts = new ConnectorBundle(
                new ConnectorManifest(m.id(), m.version(), m.synthetic(), m.soap(), ops, m.security()),
                loaded.root(), loaded.processor(), loaded.schema(), loaded.mappers(), loaded.validator(), loaded.endpoint());
        SoapInvoker invoker = new SoapInvoker(withTimeouts, new WsSecurityCredentials(USERNAME, PASSWORD));
        invokers.add(invoker);
        return invoker;
    }

    private ConnectorBundle bundle() {
        return bundle(URI.create(wm.baseUrl() + "/soap/person"));
    }

    private static ConnectorBundle bundle(URI endpoint) {
        BridgeProperties props = new BridgeProperties(new BridgeProperties.Connector("synthetic-person"),
                Map.of("person-service", new BridgeProperties.Endpoint(endpoint)), new BridgeProperties.Outbound(List.of(endpoint)));
        return ConnectorBundleLoader.load(ConnectorBundleLoader.classpathRoot("synthetic-person"), props, Set.of("test"));
    }

    private static void stub(int status, String body) {
        wm.stubFor(post(urlEqualTo("/soap/person")).willReturn(aResponse().withStatus(status)
                .withHeader("Content-Type", "text/xml; charset=UTF-8").withBody(body)));
    }

    private static String envelope(String payload) {
        return "<soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\"><soap:Body>"
                + payload.replaceFirst("(?s)<\\?xml.*?\\?>", "") + "</soap:Body></soap:Envelope>";
    }

    private static Document parse(String xml) {
        return SecureXml.parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    private static long millisSince(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
