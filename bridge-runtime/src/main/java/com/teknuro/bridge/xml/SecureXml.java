package com.teknuro.bridge.xml;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.MalformedURLException;
import java.net.URL;
import java.util.Set;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import javax.xml.validation.Validator;
import net.sf.saxon.lib.EnvironmentVariableResolver;
import net.sf.saxon.lib.Feature;
import net.sf.saxon.lib.ResourceResolver;
import net.sf.saxon.s9api.Processor;
import net.sf.saxon.trans.XPathException;
import org.apache.cxf.Bus;
import org.apache.cxf.staxutils.StaxUtils;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.w3c.dom.ls.DOMImplementationLS;
import org.w3c.dom.ls.LSInput;
import org.w3c.dom.ls.LSResourceResolver;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/**
 * The only place XML factories are created (SPEC §7.1, CONSTRAINTS C9). Library defaults aren't trusted:
 * every setting is explicit, and {@code XmlSecurityTest} proves the behaviour.
 */
public final class SecureXml {

    public static final int MAX_DEPTH = 64;
    public static final int MAX_CHILD_ELEMENTS = 10_000;
    public static final int MAX_ATTRIBUTE_COUNT = 100;
    public static final int MAX_TEXT_LENGTH = 1024 * 1024;
    public static final int MAX_XML_BYTES = 5 * 1024 * 1024;

    /** Saxon: no doc(), unparsed-text(), collection() or xsl:import/include of anything (ADR-0003). */
    public static final ResourceResolver DENY_ALL_RESOURCES = request -> {
        throw new XPathException("Resource access is disabled");
    };

    /** Saxon: environment-variable() sees nothing, so secrets in the environment stay out of mappings. */
    public static final EnvironmentVariableResolver NO_ENVIRONMENT = new EnvironmentVariableResolver() {
        @Override
        public Set<String> getAvailableEnvironmentVariables() {
            return Set.of();
        }

        @Override
        public String getEnvironmentVariable(String name) {
            return null;
        }
    };

    private SecureXml() {}

    /** Parses a namespace-aware DOM. DOCTYPE, external entities and XInclude are off; size and depth are capped. */
    public static Document parse(InputStream in) {
        byte[] bytes;
        try {
            bytes = in.readNBytes(MAX_XML_BYTES + 1);
        } catch (IOException e) {
            throw new XmlRejectedException("XML could not be read");
        }
        if (bytes.length > MAX_XML_BYTES) throw new XmlRejectedException("XML exceeds " + MAX_XML_BYTES + " bytes");
        try {
            DocumentBuilder builder = documentBuilderFactory().newDocumentBuilder();
            builder.setErrorHandler(new DefaultHandler()); // fatal errors throw; nothing is printed to stderr
            return builder.parse(new ByteArrayInputStream(bytes));
        } catch (SAXException | IOException | ParserConfigurationException e) {
            throw rejected("XML rejected", e);
        }
    }

    /**
     * Loads an XSD. Includes and imports resolve only to files in the root schema's own directory: no URLs,
     * no {@code ..}, no DTDs.
     */
    public static Schema schema(URL rootXsd) {
        String bundleDir = rootXsd.toExternalForm().substring(0, rootXsd.toExternalForm().lastIndexOf('/') + 1);
        try (InputStream in = rootXsd.openStream()) {
            SchemaFactory factory = SchemaFactory.newDefaultInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            factory.setErrorHandler(new DefaultHandler() {
                @Override
                public void error(org.xml.sax.SAXParseException e) throws SAXException {
                    throw e;
                }
            });
            factory.setResourceResolver(bundleOnly(bundleDir));
            return factory.newSchema(new StreamSource(in, rootXsd.toExternalForm()));
        } catch (SAXException | IOException | RuntimeException e) {
            throw rejected("XSD rejected", e);
        }
    }

    /** Validates a parsed node. The error never quotes the document: Xerces messages can (T2 finding). */
    public static void validate(Schema schema, Node node) {
        try {
            Validator validator = schema.newValidator();
            validator.setErrorHandler(new DefaultHandler() {
                @Override
                public void error(org.xml.sax.SAXParseException e) throws SAXException {
                    throw e;
                }
            });
            validator.validate(new DOMSource(node));
        } catch (SAXException | IOException e) {
            throw rejected("XML does not match the schema", e);
        }
    }

    /** Copies a DOM node (e.g. CXF's SOAP body payload) into its own Document, so it becomes the root. */
    public static Document toDocument(Node node) {
        if (node instanceof Document d) return d;
        try {
            Document doc = documentBuilderFactory().newDocumentBuilder().newDocument();
            doc.appendChild(doc.importNode(node, true));
            return doc;
        } catch (ParserConfigurationException e) {
            throw new XmlRejectedException("XML could not be copied");
        }
    }

    /** A Saxon Processor with all five lockdown settings (ADR-0003). Share one per bundle: compile and wrap. */
    public static Processor newProcessor() {
        Processor p = new Processor(false);
        p.setConfigurationProperty(Feature.ALLOW_EXTERNAL_FUNCTIONS, false);
        p.setConfigurationProperty(Feature.DISABLE_XSL_EVALUATE, true);
        p.setConfigurationProperty(Feature.ALLOWED_PROTOCOLS, "");
        p.setConfigurationProperty(Feature.ENVIRONMENT_VARIABLE_RESOLVER, NO_ENVIRONMENT);
        p.getUnderlyingConfiguration().setResourceResolver(DENY_ALL_RESOURCES);
        return p;
    }

    /** SPEC §7.1 limits for CXF's own StAX parsing of SOAP messages, set explicitly instead of inherited. */
    public static void applyStaxLimits(Bus bus) {
        bus.setProperty(StaxUtils.MAX_ELEMENT_DEPTH, MAX_DEPTH);
        bus.setProperty(StaxUtils.MAX_CHILD_ELEMENTS, MAX_CHILD_ELEMENTS);
        bus.setProperty(StaxUtils.MAX_ATTRIBUTE_COUNT, MAX_ATTRIBUTE_COUNT);
        bus.setProperty(StaxUtils.MAX_TEXT_LENGTH, MAX_TEXT_LENGTH);
        bus.setProperty(StaxUtils.MAX_XML_CHARACTERS, (long) MAX_XML_BYTES);
    }

    private static DocumentBuilderFactory documentBuilderFactory() throws ParserConfigurationException {
        // The JDK's own implementation, so the jdk.xml.* limits below are honoured whatever is on the classpath.
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newDefaultInstance();
        dbf.setNamespaceAware(true);
        dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        dbf.setFeature("http://xml.org/sax/features/external-general-entities", false);
        dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        dbf.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        dbf.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        dbf.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        dbf.setAttribute("jdk.xml.maxElementDepth", String.valueOf(MAX_DEPTH));
        dbf.setXIncludeAware(false);
        dbf.setExpandEntityReferences(false);
        return dbf;
    }

    private static LSResourceResolver bundleOnly(String bundleDir) {
        return (type, namespace, publicId, systemId, baseUri) -> {
            URL resolved;
            try {
                resolved = systemId == null || systemId.contains("..")
                        ? null
                        : new URL(new URL(baseUri), systemId);
            } catch (MalformedURLException e) {
                resolved = null;
            }
            if (resolved == null || !resolved.toExternalForm().startsWith(bundleDir)) {
                throw new XmlRejectedException("XSD reference outside the bundle");
            }
            try {
                LSInput input = ((DOMImplementationLS) documentBuilderFactory().newDocumentBuilder().getDOMImplementation())
                        .createLSInput();
                input.setByteStream(resolved.openStream());
                input.setSystemId(resolved.toExternalForm());
                return input;
            } catch (IOException | ParserConfigurationException e) {
                throw new XmlRejectedException("XSD reference could not be read");
            }
        };
    }

    private static XmlRejectedException rejected(String category, Exception e) {
        if (e instanceof XmlRejectedException r) return r;
        return new XmlRejectedException(category + " (" + e.getClass().getSimpleName() + ")");
    }
}
