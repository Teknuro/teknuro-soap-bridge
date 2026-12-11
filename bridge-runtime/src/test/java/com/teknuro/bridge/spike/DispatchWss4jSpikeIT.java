package com.teknuro.bridge.spike;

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

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import jakarta.xml.ws.BindingProvider;
import jakarta.xml.ws.Dispatch;
import jakarta.xml.ws.Service;
import jakarta.xml.ws.WebServiceException;
import jakarta.xml.ws.handler.MessageContext;
import java.io.StringReader;
import java.io.StringWriter;
import java.net.URL;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.security.auth.callback.Callback;
import javax.security.auth.callback.CallbackHandler;
import javax.xml.namespace.QName;
import javax.xml.transform.Source;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import org.apache.cxf.jaxws.DispatchImpl;
import org.apache.cxf.ws.security.wss4j.WSS4JOutInterceptor;
import org.apache.wss4j.common.ConfigurationConstants;
import org.apache.wss4j.common.ext.WSPasswordCallback;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * Spike 2 (tasks/todo.md T2, SPEC §14): the client features SPEC relies on all work on a
 * {@code Dispatch<Source>} in PAYLOAD mode — WSS4J UsernameToken + Timestamp, SOAPAction,
 * a custom HTTP header, CXF schema validation both ways, and a thread-local request context
 * on one shared Dispatch. Fixtures: spike-only echo WSDL/XSD, WireMock on localhost.
 */
class DispatchWss4jSpikeIT {

    private static final String NS = "urn:teknuro:spike";
    private static final String SOAP_ACTION = "urn:teknuro:spike#Echo";
    private static final String WSSE =
            "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-secext-1.0.xsd";
    private static final String WSU =
            "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-utility-1.0.xsd";
    private static final String PASSWORD_TEXT =
            "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-username-token-profile-1.0#PasswordText";
    private static final String USERNAME = "synthetic-user";
    /** Generated per run: no credential literal in the repo. */
    private static final String PASSWORD = UUID.randomUUID().toString();

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    private Dispatch<Source> dispatch;

    @BeforeEach
    void createDispatch() {
        URL wsdl = getClass().getResource("/spike/echo.wsdl");
        Service service = Service.create(wsdl, new QName(NS, "EchoService"));
        dispatch = service.createDispatch(new QName(NS, "EchoPort"), Source.class, Service.Mode.PAYLOAD);

        Map<String, Object> ctx = ((BindingProvider) dispatch).getRequestContext();
        ctx.put(BindingProvider.ENDPOINT_ADDRESS_PROPERTY, wm.baseUrl() + "/echo");
        ctx.put(BindingProvider.SOAPACTION_USE_PROPERTY, Boolean.TRUE);
        ctx.put(BindingProvider.SOAPACTION_URI_PROPERTY, SOAP_ACTION);
        ctx.put("schema-validation-enabled", "BOTH");
        // Last: from here on each thread works on its own copy of the shared settings above.
        ctx.put("thread.local.request.context", "true");

        Map<String, Object> wss = new HashMap<>();
        wss.put(ConfigurationConstants.ACTION, ConfigurationConstants.USERNAME_TOKEN + " " + ConfigurationConstants.TIMESTAMP);
        wss.put(ConfigurationConstants.USER, USERNAME);
        wss.put(ConfigurationConstants.PASSWORD_TYPE, "PasswordText");
        wss.put(ConfigurationConstants.PW_CALLBACK_REF, (CallbackHandler) DispatchWss4jSpikeIT::supplyPassword);
        ((DispatchImpl<?>) dispatch).getClient().getOutInterceptors().add(new WSS4JOutInterceptor(wss));
    }

    @Test
    void sendsUsernameTokenTimestampSoapActionAndCorrelationHeader() throws Exception {
        stubEcho("hello");
        setCorrelationId("corr-1");

        String response = invoke("hello");

        assertThat(response).contains("<message>hello</message>");
        wm.verify(1, postRequestedFor(urlEqualTo("/echo"))
                .withHeader("SOAPAction", containing(SOAP_ACTION))
                .withHeader("X-Correlation-ID", equalTo("corr-1"))
                .withRequestBody(matchingXPath("//wsse:UsernameToken/wsse:Username[text()='" + USERNAME + "']")
                        .withXPathNamespace("wsse", WSSE))
                .withRequestBody(matchingXPath("//wsse:UsernameToken/wsse:Password[@Type='" + PASSWORD_TEXT + "']")
                        .withXPathNamespace("wsse", WSSE))
                .withRequestBody(matchingXPath("//wsu:Timestamp/wsu:Created")
                        .withXPathNamespace("wsu", WSU))
                .withRequestBody(matchingXPath("//e:EchoRequest/message[text()='hello']")
                        .withXPathNamespace("e", NS)));
    }

    @Test
    void rejectsSchemaInvalidRequestBeforeSending() {
        stubEcho("unused");

        // XSD: message maxLength 20.
        assertThatThrownBy(() -> invoke("x".repeat(21))).isInstanceOf(WebServiceException.class);

        assertThat(wm.getAllServeEvents()).isEmpty();
    }

    @Test
    void rejectsSchemaInvalidResponse() {
        stubEcho("y".repeat(21));

        assertThatThrownBy(() -> invoke("ok")).isInstanceOf(WebServiceException.class);

        assertThat(wm.getAllServeEvents()).hasSize(1);
    }

    @Test
    void sharedDispatchKeepsRequestContextPerThread() throws Exception {
        wm.stubFor(post(urlEqualTo("/echo")).willReturn(aResponse()
                .withFixedDelay(300)
                .withHeader("Content-Type", "text/xml; charset=UTF-8")
                .withBody(envelope("pong"))));
        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<String>> calls = new java.util.ArrayList<>();
            for (int i = 0; i < threads; i++) {
                String id = "t" + i;
                calls.add(pool.submit(() -> {
                    start.await();
                    setCorrelationId("corr-" + id);
                    return invoke(id);
                }));
            }
            start.countDown();
            for (Future<String> call : calls) assertThat(call.get()).contains("pong");
        } finally {
            pool.shutdownNow();
        }

        List<LoggedRequest> requests = wm.findAll(postRequestedFor(urlEqualTo("/echo")));
        assertThat(requests).hasSize(threads);
        for (LoggedRequest r : requests) {
            String id = r.getBodyAsString().replaceAll("(?s).*<message>(t\\d+)</message>.*", "$1");
            assertThat(r.getHeader("X-Correlation-ID")).isEqualTo("corr-" + id);
        }
    }

    // --- helpers ---

    private static void supplyPassword(Callback[] callbacks) {
        for (Callback c : callbacks) {
            if (c instanceof WSPasswordCallback pc && USERNAME.equals(pc.getIdentifier())) pc.setPassword(PASSWORD);
        }
    }

    private void setCorrelationId(String id) {
        ((BindingProvider) dispatch).getRequestContext()
                .put(MessageContext.HTTP_REQUEST_HEADERS, Map.of("X-Correlation-ID", List.of(id)));
    }

    private String invoke(String message) throws Exception {
        String payload = "<e:EchoRequest xmlns:e=\"" + NS + "\"><message>" + message + "</message></e:EchoRequest>";
        Source response = dispatch.invoke(new StreamSource(new StringReader(payload)));
        StringWriter out = new StringWriter();
        TransformerFactory.newInstance().newTransformer().transform(response, new StreamResult(out));
        return out.toString();
    }

    private static void stubEcho(String message) {
        wm.stubFor(post(urlEqualTo("/echo")).willReturn(aResponse()
                .withHeader("Content-Type", "text/xml; charset=UTF-8")
                .withBody(envelope(message))));
    }

    private static String envelope(String message) {
        return "<soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\"><soap:Body>"
                + "<e:EchoResponse xmlns:e=\"" + NS + "\"><message>" + message + "</message></e:EchoResponse>"
                + "</soap:Body></soap:Envelope>";
    }
}
