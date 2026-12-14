package com.teknuro.bridge.soap;

import com.teknuro.bridge.connector.ConnectorBundle;
import com.teknuro.bridge.connector.ConnectorManifest;
import com.teknuro.bridge.connector.ConnectorManifest.Operation;
import com.teknuro.bridge.mapping.MappingException;
import com.teknuro.bridge.xml.SecureXml;
import com.teknuro.bridge.xml.XmlRejectedException;
import jakarta.xml.ws.BindingProvider;
import jakarta.xml.ws.Dispatch;
import jakarta.xml.ws.Response;
import jakarta.xml.ws.Service;
import jakarta.xml.ws.WebServiceException;
import jakarta.xml.ws.handler.MessageContext;
import jakarta.xml.ws.soap.SOAPFaultException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URL;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.security.auth.callback.CallbackHandler;
import javax.xml.namespace.QName;
import javax.xml.stream.XMLStreamException;
import javax.xml.transform.Source;
import javax.xml.transform.dom.DOMSource;
import org.apache.cxf.Bus;
import org.apache.cxf.BusFactory;
import org.apache.cxf.jaxws.DispatchImpl;
import org.apache.cxf.configuration.jsse.TLSClientParameters;
import org.apache.cxf.transport.http.HTTPConduit;
import org.apache.cxf.transports.http.configuration.HTTPClientPolicy;
import org.apache.cxf.ws.security.wss4j.WSS4JOutInterceptor;
import org.apache.wss4j.common.ConfigurationConstants;
import org.apache.wss4j.common.ext.WSPasswordCallback;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Calls the connector's SOAP operations (ADR-0002, ADR-0009). One shared {@code Dispatch<Source>} per
 * operation in PAYLOAD mode, on a private CXF bus with the SPEC §7.1 StAX limits. Payloads are validated
 * with {@link SecureXml} both ways (not CXF's validator, whose errors and logs quote payload values).
 */
public final class SoapInvoker implements AutoCloseable {

    private static final String CORRELATION_HEADER = "X-Correlation-ID";

    private final Bus bus;
    private final ConnectorBundle bundle;
    private final Map<String, Dispatch<Source>> dispatches = new LinkedHashMap<>();
    private final Map<String, Long> deadlinesMs = new HashMap<>();
    private final TLSClientParameters tls;

    public SoapInvoker(ConnectorBundle bundle, WsSecurityCredentials credentials) {
        this(bundle, credentials, null);
    }

    /** {@code tls} from {@link TlsProperties}; {@code null} uses the JDK's default trust store and no client certificate. */
    public SoapInvoker(ConnectorBundle bundle, WsSecurityCredentials credentials, TlsProperties tls) {
        this.bundle = bundle;
        this.tls = TlsConfig.clientParameters(tls);
        this.bus = BusFactory.newInstance().createBus();
        SecureXml.applyStaxLimits(bus);
        ConnectorManifest.Soap soap = bundle.manifest().soap();
        Bus previous = BusFactory.getThreadDefaultBus(false);
        BusFactory.setThreadDefaultBus(bus);
        try {
            URL wsdl = new URL(bundle.root(), soap.wsdl());
            Service service = Service.create(wsdl, QName.valueOf(soap.service()));
            for (Operation op : bundle.manifest().operations()) {
                dispatches.put(op.id(), dispatch(service, QName.valueOf(soap.port()), op, credentials));
                deadlinesMs.put(op.id(), (long) op.timeouts().connectMs() + op.timeouts().receiveMs());
            }
        } catch (IOException e) {
            throw new IllegalStateException("WSDL could not be read");
        } finally {
            BusFactory.setThreadDefaultBus(previous);
        }
    }

    /**
     * Sends one payload and returns the validated response payload as its own Document.
     *
     * @throws MappingException if {@code payloadXml} doesn't match the XSD (a connector bug; nothing is sent)
     * @throws UpstreamException for every upstream failure
     */
    public Document invoke(String operationId, String payloadXml, String correlationId) {
        return invoke(operationId, payloadXml, correlationId, Map.of());
    }

    /** {@code traceHeaders}: W3C trace context for the upstream (Q10), already filtered by the caller. */
    public Document invoke(String operationId, String payloadXml, String correlationId, Map<String, String> traceHeaders) {
        Dispatch<Source> dispatch = dispatches.get(operationId);
        if (dispatch == null) throw new IllegalArgumentException("unknown operation " + operationId);
        Document request = validatedRequest(payloadXml);

        Map<String, List<String>> headers = new HashMap<>();
        traceHeaders.forEach((name, value) -> headers.put(name, List.of(value)));
        headers.put(CORRELATION_HEADER, List.of(correlationId));
        dispatch.getRequestContext().put(MessageContext.HTTP_REQUEST_HEADERS, headers);
        Response<Source> pending = dispatch.invokeAsync(new DOMSource(request));
        Source response;
        try {
            response = pending.get(deadlinesMs.get(operationId), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new UpstreamException.Timeout();
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new UpstreamException.Timeout();
        } catch (ExecutionException e) {
            throw fromFailure(e.getCause());
        }
        return validatedResponse(response);
    }

    @Override
    public void close() {
        bus.shutdown(true);
    }

    @Override
    public String toString() {
        return "SoapInvoker[connector=" + bundle.manifest().id() + ", operations=" + dispatches.keySet() + "]";
    }

    private Dispatch<Source> dispatch(Service service, QName port, Operation op, WsSecurityCredentials credentials) {
        Dispatch<Source> d = service.createDispatch(port, Source.class, Service.Mode.PAYLOAD);
        Map<String, Object> ctx = d.getRequestContext();
        ctx.put(BindingProvider.ENDPOINT_ADDRESS_PROPERTY, bundle.endpoint().toString());
        ctx.put(BindingProvider.SOAPACTION_USE_PROPERTY, Boolean.TRUE);
        ctx.put(BindingProvider.SOAPACTION_URI_PROPERTY, op.soapAction());
        ctx.put("source-preferred-format", "dom");
        // Last (ADR-0002): from here on each thread works on its own copy of the settings above.
        ctx.put("thread.local.request.context", "true");

        var client = ((DispatchImpl<?>) d).getClient();
        HTTPClientPolicy policy = new HTTPClientPolicy();
        policy.setConnectionTimeout(op.timeouts().connectMs());
        policy.setReceiveTimeout(op.timeouts().receiveMs());
        policy.setAutoRedirect(false);
        // T24: chunked request bodies (CXF chunks above 4096 bytes) failed on this conduit with EOFException → 502.
        // Requests are bounded (256 KiB JSON, XSD-valid payload), so buffering them for a Content-Length is cheap.
        policy.setAllowChunking(false);
        HTTPConduit conduit = (HTTPConduit) client.getConduit();
        conduit.setClient(policy);
        if (tls != null) conduit.setTlsClientParameters(tls);

        if ("usernameToken".equals(bundle.manifest().security().wsSecurity())) {
            client.getOutInterceptors().add(new WSS4JOutInterceptor(usernameToken(credentials)));
        }
        return d;
    }

    private static Map<String, Object> usernameToken(WsSecurityCredentials credentials) {
        if (credentials == null || credentials.username() == null || credentials.password() == null) {
            throw new IllegalStateException("bridge.ws-security.username and .password are required for usernameToken");
        }
        String password = credentials.password();
        Map<String, Object> wss = new HashMap<>();
        wss.put(ConfigurationConstants.ACTION, ConfigurationConstants.USERNAME_TOKEN + " " + ConfigurationConstants.TIMESTAMP);
        wss.put(ConfigurationConstants.USER, credentials.username());
        wss.put(ConfigurationConstants.PASSWORD_TYPE, "PasswordText");
        wss.put(ConfigurationConstants.PW_CALLBACK_REF, (CallbackHandler) callbacks -> {
            for (var c : callbacks) {
                if (c instanceof WSPasswordCallback pc && credentials.username().equals(pc.getIdentifier())) pc.setPassword(password);
            }
        });
        return wss;
    }

    private Document validatedRequest(String payloadXml) {
        try {
            Document doc = SecureXml.parse(new ByteArrayInputStream(payloadXml.getBytes(StandardCharsets.UTF_8)));
            SecureXml.validate(bundle.schema(), doc);
            return doc;
        } catch (XmlRejectedException e) {
            throw new MappingException("request payload does not match the connector XSD");
        }
    }

    private Document validatedResponse(Source response) {
        if (!(response instanceof DOMSource dom) || dom.getNode() == null) {
            throw new UpstreamException.InvalidResponse(UpstreamException.InvalidResponse.Reason.UNSAFE_OR_MALFORMED);
        }
        Document doc = SecureXml.toDocument(dom.getNode());
        try {
            SecureXml.validate(bundle.schema(), doc);
        } catch (XmlRejectedException e) {
            throw new UpstreamException.InvalidResponse(UpstreamException.InvalidResponse.Reason.SCHEMA);
        }
        return doc;
    }

    /** ADR-0009: map on the first cause, timeout before ConnectException before IOException. */
    static RuntimeException fromFailure(Throwable failure) {
        // CXF reports its own response-parsing failures (StAX limits, malformed XML) as SOAPFaultException
        // too; only those carry an XMLStreamException. Check that before treating it as a real SOAP Fault.
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof XMLStreamException) {
                return new UpstreamException.InvalidResponse(UpstreamException.InvalidResponse.Reason.UNSAFE_OR_MALFORMED);
            }
        }
        if (failure instanceof SOAPFaultException fault) return new UpstreamException.Fault(detailElement(fault));
        Throwable cause = failure instanceof WebServiceException ? failure.getCause() : failure;
        return switch (cause) {
            case HttpTimeoutException e -> new UpstreamException.Timeout();
            case ConnectException e -> new UpstreamException.Unavailable();
            case IOException e -> new UpstreamException.Unavailable();
            case null, default -> new UpstreamException.InvalidResponse(UpstreamException.InvalidResponse.Reason.UNSAFE_OR_MALFORMED);
        };
    }

    private static QName detailElement(SOAPFaultException fault) {
        var detail = fault.getFault() == null ? null : fault.getFault().getDetail();
        if (detail == null) return null;
        for (Node n = detail.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e) return new QName(e.getNamespaceURI(), e.getLocalName());
        }
        return null;
    }
}
