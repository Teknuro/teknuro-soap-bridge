package com.teknuro.bridge.connector;

import com.teknuro.bridge.connector.ConnectorManifest.Fault;
import com.teknuro.bridge.connector.ConnectorManifest.Operation;
import com.teknuro.bridge.mapping.MappingException;
import com.teknuro.bridge.mapping.XsltMapper;
import com.teknuro.bridge.soap.EndpointAllowlist;
import com.teknuro.bridge.validation.RequestValidator;
import com.teknuro.bridge.xml.SecureXml;
import com.teknuro.bridge.xml.XmlRejectedException;
import java.io.IOException;
import java.io.InputStream;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import javax.xml.validation.Schema;
import net.sf.saxon.s9api.Processor;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Loads one connector bundle and validates it fail-fast (SPEC §5.1, slice subset: files exist, XSD and XSLT
 * compile, at most 2 operations, unique routes, every route in openapi.yaml, endpoint allowlisted). Every failure is an
 * {@link IllegalStateException} that names the problem, never file contents.
 */
public final class ConnectorBundleLoader {

    public static final int MAX_OPERATIONS = 2;
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9-]*");
    private static final Pattern FAULT_MATCH = Pattern.compile("\\{[^{}\\s]+}[A-Za-z_][\\w.-]*");
    private static final Pattern FAULT_TYPE = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private ConnectorBundleLoader() {}

    /** {@code classpath:/connector/<id>/}, as packaged by a connector module. */
    public static URL classpathRoot(String connectorId) {
        if (connectorId == null || !ID.matcher(connectorId).matches()) {
            throw new IllegalStateException("bridge.connector.id must match " + ID.pattern());
        }
        URL manifest = ConnectorBundleLoader.class.getResource("/connector/" + connectorId + "/connector.yaml");
        if (manifest == null) throw new IllegalStateException("no connector bundle '" + connectorId + "' on the classpath");
        try {
            return URI.create(manifest.toExternalForm().replaceFirst("connector\\.yaml$", "")).toURL();
        } catch (MalformedURLException e) {
            throw new IllegalStateException("bad bundle location for '" + connectorId + "'");
        }
    }

    public static ConnectorBundle load(URL root, BridgeProperties props, Set<String> activeProfiles) {
        ConnectorManifest m = readManifest(root);
        String expectedId = props.connector() == null ? null : props.connector().id();
        if (!required(m.id(), "id").equals(expectedId)) {
            throw new IllegalStateException("connector.yaml id '" + m.id() + "' does not match bridge.connector.id '" + expectedId + "'");
        }
        var soap = required(m.soap(), "soap");
        exists(root, required(soap.wsdl(), "soap.wsdl"));
        Schema schema = schema(root, required(soap.xsd(), "soap.xsd"));

        var operations = required(m.operations(), "operations");
        if (operations.isEmpty() || operations.size() > MAX_OPERATIONS) {
            throw new IllegalStateException("connector.yaml must declare 1 to at most " + MAX_OPERATIONS + " operations, found " + operations.size());
        }
        Processor processor = SecureXml.newProcessor();
        Map<String, XsltMapper> mappers = new LinkedHashMap<>();
        Set<String> routes = new HashSet<>();
        for (Operation op : operations) {
            String opId = required(op.id(), "operations[].id");
            var http = required(op.http(), "operations[" + opId + "].http");
            String route = required(http.method(), "http.method") + " " + required(http.path(), "http.path");
            if (!routes.add(route)) throw new IllegalStateException("duplicate route " + route);
            if (mappers.containsKey(opId)) throw new IllegalStateException("duplicate operation id " + opId);
            checkFaults(opId, op.faults());
            URL request = exists(root, required(required(op.request(), "request").xslt(), "request.xslt"));
            URL response = exists(root, required(required(op.response(), "response").xslt(), "response.xslt"));
            try {
                mappers.put(opId, new XsltMapper(processor, request, response));
            } catch (MappingException e) {
                throw new IllegalStateException("operation " + opId + ": " + e.getMessage());
            }
        }

        RequestValidator validator = RequestValidator.load(exists(root, "openapi.yaml"), operations);

        URI endpoint = EndpointAllowlist.resolve(
                required(soap.endpointRef(), "soap.endpointRef"), urls(props), props.outbound().allowedEndpoints(), activeProfiles);
        return new ConnectorBundle(m, root, processor, schema, Map.copyOf(mappers), validator, endpoint);
    }

    /** {@code faults:} entries: an exact {@code {ns}Local} detail element, a 4xx/5xx status, a lower-case type suffix. */
    private static void checkFaults(String opId, List<Fault> faults) {
        if (faults == null) return;
        for (int i = 0; i < faults.size(); i++) {
            Fault f = faults.get(i);
            String at = "operation " + opId + " faults[" + i + "]";
            if (f.match() == null || !FAULT_MATCH.matcher(f.match()).matches()) throw new IllegalStateException(at + ".match must be {namespace}LocalName");
            if (f.status() < 400 || f.status() > 599) throw new IllegalStateException(at + ".status must be 4xx or 5xx");
            if (f.type() == null || !FAULT_TYPE.matcher(f.type()).matches()) throw new IllegalStateException(at + ".type must match " + FAULT_TYPE.pattern());
        }
    }

    private static ConnectorManifest readManifest(URL root) {
        try (InputStream in = exists(root, "connector.yaml").openStream()) {
            Object yaml = new Yaml(new SafeConstructor(new LoaderOptions())).load(in);
            return JSON.convertValue(yaml, ConnectorManifest.class);
        } catch (IOException | RuntimeException e) {
            if (e instanceof IllegalStateException ise) throw ise;
            String why = e instanceof JacksonException je ? je.getOriginalMessage() : e.getClass().getSimpleName();
            throw new IllegalStateException("connector.yaml is invalid: " + why);
        }
    }

    private static Schema schema(URL root, String path) {
        try {
            return SecureXml.schema(exists(root, path));
        } catch (XmlRejectedException e) {
            throw new IllegalStateException(path + " does not compile: " + e.getMessage());
        }
    }

    /** Resolves a bundle-relative path and checks the file is there. No absolute paths, schemes or {@code ..}. */
    private static URL exists(URL root, String path) {
        if (path.startsWith("/") || path.contains("..") || path.contains(":") || path.contains("\\")) {
            throw new IllegalStateException("path outside the bundle: " + path);
        }
        try {
            URL url = new URL(root, path);
            try (InputStream ignored = url.openStream()) {
                return url;
            }
        } catch (IOException e) {
            throw new IllegalStateException("missing file in bundle: " + path);
        }
    }

    private static Map<String, URI> urls(BridgeProperties props) {
        Map<String, URI> urls = new LinkedHashMap<>();
        props.endpoints().forEach((ref, endpoint) -> {
            if (endpoint != null && endpoint.url() != null) urls.put(ref, endpoint.url());
        });
        return urls;
    }

    private static <T> T required(T value, String field) {
        if (value == null) throw new IllegalStateException("connector.yaml: missing " + field);
        return value;
    }
}
