package com.teknuro.bridge.mapping;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.net.URL;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.xml.transform.stream.StreamSource;
import net.sf.saxon.s9api.Processor;
import net.sf.saxon.s9api.QName;
import net.sf.saxon.s9api.SaxonApiException;
import net.sf.saxon.s9api.XdmAtomicValue;
import net.sf.saxon.s9api.Xslt30Transformer;
import net.sf.saxon.s9api.XsltExecutable;
import org.w3c.dom.Document;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs one operation's XSLT mappings (SPEC §5.1, ADR-0003). Stylesheets are compiled once, from streams we
 * open, with the bundle's locked-down {@link Processor}; the same Processor wraps the response DOM.
 */
public final class XsltMapper {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final QName REQUEST = new QName("request");

    private final Processor processor;
    private final XsltExecutable request;
    private final XsltExecutable response;

    public XsltMapper(Processor processor, URL requestXsl, URL responseXsl) {
        this.processor = processor;
        this.request = compile(processor, requestXsl);
        this.response = compile(processor, responseXsl);
    }

    /** The request stylesheet's {@code request} parameter: {@code {operation, path, query, body}}. */
    public static String mappingInput(String operation, Map<String, String> path, Map<String, String> query, JsonNode body) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("operation", operation);
        input.put("path", path);
        input.put("query", query);
        input.put("body", body);
        return JSON.writeValueAsString(input);
    }

    /** Normalised request JSON → SOAP body payload XML. */
    public String toSoapPayload(String mappingInput) {
        try {
            Xslt30Transformer t = request.load30();
            t.setStylesheetParameters(Map.of(REQUEST, new XdmAtomicValue(mappingInput)));
            StringWriter out = new StringWriter();
            t.callTemplate(null, t.newSerializer(out));
            return out.toString();
        } catch (SaxonApiException e) {
            throw new MappingException("request mapping failed");
        }
    }

    /** SOAP body payload (already parsed by SecureXml) → response JSON. */
    public String toJson(Document payload) {
        try {
            Xslt30Transformer t = response.load30();
            StringWriter out = new StringWriter();
            t.applyTemplates(processor.newDocumentBuilder().wrap(payload), t.newSerializer(out));
            return out.toString();
        } catch (SaxonApiException e) {
            throw new MappingException("response mapping failed");
        }
    }

    private static XsltExecutable compile(Processor processor, URL xsl) {
        try (InputStream in = xsl.openStream()) {
            return processor.newXsltCompiler().compile(new StreamSource(in, xsl.toExternalForm()));
        } catch (IOException | SaxonApiException e) {
            throw new MappingException("stylesheet does not compile: " + xsl.getPath().substring(xsl.getPath().lastIndexOf('/') + 1));
        }
    }
}
