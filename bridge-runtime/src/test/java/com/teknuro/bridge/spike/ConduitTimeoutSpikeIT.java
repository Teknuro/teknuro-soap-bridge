package com.teknuro.bridge.spike;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import jakarta.xml.ws.BindingProvider;
import jakarta.xml.ws.Dispatch;
import jakarta.xml.ws.Service;
import jakarta.xml.ws.WebServiceException;
import java.io.IOException;
import java.io.StringReader;
import java.net.ConnectException;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import javax.xml.namespace.QName;
import javax.xml.transform.Source;
import javax.xml.transform.stream.StreamSource;
import org.apache.cxf.endpoint.Client;
import org.apache.cxf.jaxws.DispatchImpl;
import org.apache.cxf.transport.http.HTTPConduit;
import org.apache.cxf.transports.http.configuration.HTTPClientPolicy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * Spike 3 (tasks/todo.md T3, SPEC §14, ADR-0009): how the default CXF conduit (java.net.http) treats
 * timeouts, and which exception reaches us for each transport failure, because SPEC §12's
 * fromTransportFailure maps on exception type only.
 *
 * <p>Findings pinned here: ReceiveTimeout is a read-<em>inactivity</em> timeout (late headers and a
 * stall after headers both trip it), not a total deadline. The transport exception is the
 * <em>first cause</em> of the WebServiceException; the root cause differs per conduit
 * (e.g. ConnectException wraps ClosedChannelException on java.net.http).
 */
class ConduitTimeoutSpikeIT {

    private static final String NS = "urn:teknuro:spike";
    private static final long RECEIVE_TIMEOUT_MS = 1_000;
    /** ReceiveTimeout plus 500 ms slack for a loaded CI machine. */
    private static final long DEADLINE_MS = RECEIVE_TIMEOUT_MS + 500;

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    private Dispatch<Source> dispatch;
    private Client client;

    @BeforeEach
    void createDispatch() {
        Service service = Service.create(getClass().getResource("/spike/echo.wsdl"), new QName(NS, "EchoService"));
        dispatch = service.createDispatch(new QName(NS, "EchoPort"), Source.class, Service.Mode.PAYLOAD);
        pointAt(wm.baseUrl() + "/echo");
        client = ((DispatchImpl<?>) dispatch).getClient();

        HTTPClientPolicy policy = new HTTPClientPolicy();
        policy.setConnectionTimeout(1_000);
        policy.setReceiveTimeout(RECEIVE_TIMEOUT_MS);
        ((HTTPConduit) client.getConduit()).setClient(policy);
    }

    @Test
    void defaultConduitIsJavaNetHttp() {
        assertThat(client.getConduit().getClass().getSimpleName()).isEqualTo("HttpClientHTTPConduit");
    }

    @Test
    void receiveTimeoutFiresWhenHeadersAreLate() {
        wm.stubFor(post(urlEqualTo("/echo")).willReturn(okEnvelope().withFixedDelay(3_000)));

        long start = System.nanoTime();
        Throwable failure = catchThrowable(this::invoke);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertThat(failure).isInstanceOf(WebServiceException.class);
        assertThat(failure.getCause()).isInstanceOfAny(HttpTimeoutException.class, SocketTimeoutException.class);
        assertThat(elapsedMs).isLessThan(DEADLINE_MS);
    }

    @Test
    void receiveTimeoutFiresWhenBodyStallsAfterHeaders() {
        // Headers immediately, then 2 body chunks 1.5 s apart: the java.net.http gap CXF documents.
        wm.stubFor(post(urlEqualTo("/echo")).willReturn(okEnvelope().withChunkedDribbleDelay(2, 3_000)));

        long start = System.nanoTime();
        Throwable failure = catchThrowable(this::invoke);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertThat(failure).isInstanceOf(WebServiceException.class);
        assertThat(failure.getCause()).isInstanceOfAny(HttpTimeoutException.class, SocketTimeoutException.class);
        assertThat(elapsedMs).isLessThan(DEADLINE_MS);
    }

    @Test
    void receiveTimeoutIsPerReadSoATricklingBodyIsNotBounded() {
        // Characterisation: 10 chunks 300 ms apart never leave a 1 s gap, so the call succeeds well past
        // ReceiveTimeout. A total deadline, if wanted, is not CXF's job (tasks/todo.md T3 finding).
        wm.stubFor(post(urlEqualTo("/echo")).willReturn(okEnvelope().withChunkedDribbleDelay(10, 3_000)));

        long start = System.nanoTime();
        Throwable failure = catchThrowable(this::invoke);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertThat(failure).isNull();
        assertThat(elapsedMs).isGreaterThan(DEADLINE_MS);
    }

    @Test
    void connectionRefusedSurfacesAsConnectException() throws IOException {
        int closedPort;
        try (ServerSocket s = new ServerSocket(0)) {
            closedPort = s.getLocalPort();
        }
        pointAt("http://localhost:" + closedPort + "/echo");

        Throwable failure = catchThrowable(this::invoke);

        assertThat(failure).isInstanceOf(WebServiceException.class);
        assertThat(failure.getCause()).isInstanceOf(ConnectException.class);
    }

    @Test
    void connectionResetIsAnIoFailureNotATimeout() {
        wm.stubFor(post(urlEqualTo("/echo")).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

        Throwable failure = catchThrowable(this::invoke);

        assertThat(failure).isInstanceOf(WebServiceException.class);
        assertThat(failure.getCause()).isInstanceOf(IOException.class)
                .isNotInstanceOfAny(HttpTimeoutException.class, SocketTimeoutException.class, ConnectException.class);
    }

    @Test
    void emptyResponseIsAnIoFailureNotATimeout() {
        wm.stubFor(post(urlEqualTo("/echo")).willReturn(aResponse().withFault(Fault.EMPTY_RESPONSE)));

        Throwable failure = catchThrowable(this::invoke);

        assertThat(failure).isInstanceOf(WebServiceException.class);
        assertThat(failure.getCause()).isInstanceOf(IOException.class)
                .isNotInstanceOfAny(HttpTimeoutException.class, SocketTimeoutException.class, ConnectException.class);
    }

    @Test
    void redirectIsNotFollowed() {
        wm.stubFor(post(urlEqualTo("/echo")).willReturn(aResponse().withStatus(302).withHeader("Location", wm.baseUrl() + "/target")));
        wm.stubFor(post(urlEqualTo("/target")).willReturn(okEnvelope()));

        Throwable failure = catchThrowable(this::invoke);

        assertThat(failure).isInstanceOf(WebServiceException.class);
        wm.verify(0, postRequestedFor(urlEqualTo("/target")));
    }

    // --- helpers ---

    private void pointAt(String url) {
        ((BindingProvider) dispatch).getRequestContext().put(BindingProvider.ENDPOINT_ADDRESS_PROPERTY, url);
    }

    private void invoke() {
        dispatch.invoke(new StreamSource(new StringReader(
                "<e:EchoRequest xmlns:e=\"" + NS + "\"><message>hi</message></e:EchoRequest>")));
    }

    private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder okEnvelope() {
        return aResponse().withHeader("Content-Type", "text/xml; charset=UTF-8").withBody(
                "<soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\"><soap:Body>"
                        + "<e:EchoResponse xmlns:e=\"" + NS + "\"><message>hi</message></e:EchoResponse>"
                        + "</soap:Body></soap:Envelope>");
    }
}
