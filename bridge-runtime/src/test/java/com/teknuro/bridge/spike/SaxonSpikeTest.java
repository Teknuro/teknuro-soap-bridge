package com.teknuro.bridge.spike;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.stream.StreamSource;
import net.sf.saxon.lib.Feature;
import net.sf.saxon.s9api.Processor;
import net.sf.saxon.s9api.QName;
import net.sf.saxon.s9api.SaxonApiException;
import net.sf.saxon.s9api.Serializer;
import net.sf.saxon.s9api.XdmAtomicValue;
import net.sf.saxon.s9api.XdmNode;
import net.sf.saxon.s9api.Xslt30Transformer;
import net.sf.saxon.s9api.XsltExecutable;
import net.sf.saxon.trans.XPathException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.xml.sax.InputSource;

/**
 * Spike 4 (tasks/todo.md T4, SPEC §7.1, ADR-0003): Saxon-HE 13.1 can do the JSON⇄XML mappings with
 * json-to-xml()/xml-to-json(), and a locked-down Processor refuses everything a connector stylesheet
 * must not do: read files or URLs, write files, evaluate dynamic XPath, read environment variables.
 */
class SaxonSpikeTest {

    private static final String NS = "urn:teknuro:spike";
    private static final String XSL = "http://www.w3.org/1999/XSL/Transform";

    @RegisterExtension
    static WireMockExtension canary = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    /** One Processor compiles and wraps: Saxon rejects nodes from a different Configuration. */
    private static final Processor PROCESSOR = lockedDownProcessor();

    @TempDir
    Path tmp;

    // --- mapping ---

    @Test
    void requestMappingTurnsJsonStringParameterIntoNamespacedXml() throws Exception {
        XsltExecutable xslt = compileClasspath("/spike/request.xsl");
        Xslt30Transformer t = xslt.load30();
        t.setStylesheetParameters(Map.of(new QName("request"), new XdmAtomicValue("{\"message\":\"hello\"}")));

        String xml = serialize(t, null);

        assertThat(xml).isEqualTo("<e:EchoRequest xmlns:e=\"urn:teknuro:spike\"><message>hello</message></e:EchoRequest>");
    }

    @Test
    void responseMappingTurnsPreParsedXmlIntoJson() throws Exception {
        XsltExecutable xslt = compileClasspath("/spike/response.xsl");
        Xslt30Transformer t = xslt.load30();
        XdmNode input = PROCESSOR.newDocumentBuilder().wrap(
                hardenedParse("<e:EchoResponse xmlns:e=\"" + NS + "\"><message>hi \"there\"</message></e:EchoResponse>"));
        t.setGlobalContextItem(input);

        String json = serialize(t, input);

        assertThat(json).isEqualTo("{\"message\":\"hi \\\"there\\\"\"}");
    }

    // --- lockdown ---

    @Test
    void docOnFileUriIsRefused() throws Exception {
        // A well-formed XML target: without the lockdown this read would succeed, not fail on parsing.
        Path secret = Files.writeString(tmp.resolve("secret.xml"), "<secret>s3</secret>");
        assertRefused("<xsl:sequence select=\"string(doc('" + secret.toUri() + "'))\"/>");
    }

    @Test
    void docOnHttpUriIsRefusedAndNoRequestLeaves() {
        assertRefused("<xsl:sequence select=\"string(doc('" + canary.baseUrl() + "/doc'))\"/>");
        assertThat(canary.getAllServeEvents()).isEmpty();
    }

    @Test
    void unparsedTextIsRefusedAndNoRequestLeaves() {
        assertRefused("<xsl:sequence select=\"unparsed-text('file:///etc/hosts')\"/>");
        assertRefused("<xsl:sequence select=\"unparsed-text('" + canary.baseUrl() + "/txt')\"/>");
        assertThat(canary.getAllServeEvents()).isEmpty();
    }

    @Test
    void collectionIsRefused() throws Exception {
        Files.writeString(tmp.resolve("a.xml"), "<a/>");
        assertRefused("<xsl:sequence select=\"count(collection('" + tmp.toUri() + "?select=*.xml'))\"/>");
    }

    @Test
    void xslEvaluateIsRefused() {
        assertRefused("<xsl:evaluate xpath=\"'1+1'\"/>");
    }

    @Test
    void resultDocumentCannotWriteFiles() {
        Path target = tmp.resolve("written.txt");
        assertRefused("<xsl:result-document href=\"" + target.toUri() + "\" method=\"text\">x</xsl:result-document>");
        assertThat(Files.exists(target)).isFalse();
    }

    @Test
    void environmentVariablesAreInvisible() throws Exception {
        String out = run(stylesheet(
                "<xsl:sequence select=\"string-join(available-environment-variables(), ',') || '|' || environment-variable('PATH')\"/>"));

        assertThat(out).isEqualTo("|");
    }

    @Test
    void importOutsideTheBundleIsRefused() {
        String xsl = "<xsl:stylesheet version=\"3.0\" xmlns:xsl=\"" + XSL + "\">"
                + "<xsl:import href=\"" + canary.baseUrl() + "/evil.xsl\"/>"
                + "<xsl:template name=\"xsl:initial-template\"/></xsl:stylesheet>";
        assertThatThrownBy(() -> compile(xsl)).isInstanceOf(SaxonApiException.class);
        assertThat(canary.getAllServeEvents()).isEmpty();
    }

    // --- the lockdown under test (T5 promotes this into SecureXml) ---

    static Processor lockedDownProcessor() {
        Processor p = new Processor(false);
        p.setConfigurationProperty(Feature.ALLOW_EXTERNAL_FUNCTIONS, false);
        p.setConfigurationProperty(Feature.DISABLE_XSL_EVALUATE, true);
        p.setConfigurationProperty(Feature.ALLOWED_PROTOCOLS, "");
        var config = p.getUnderlyingConfiguration();
        config.setResourceResolver(request -> {
            throw new XPathException("Resource access is disabled: " + request.nature);
        });
        p.setConfigurationProperty(Feature.ENVIRONMENT_VARIABLE_RESOLVER, new net.sf.saxon.lib.EnvironmentVariableResolver() {
            @Override
            public java.util.Set<String> getAvailableEnvironmentVariables() {
                return java.util.Set.of();
            }

            @Override
            public String getEnvironmentVariable(String name) {
                return null;
            }
        });
        return p;
    }

    // --- helpers ---

    /** We open the stream ourselves; the URL is only the base URI, so Saxon never fetches anything. */
    private static XsltExecutable compileClasspath(String resource) throws Exception {
        var url = SaxonSpikeTest.class.getResource(resource);
        try (var in = url.openStream()) {
            return PROCESSOR.newXsltCompiler().compile(new StreamSource(in, url.toExternalForm()));
        }
    }

    private static XsltExecutable compile(String xsl) throws SaxonApiException {
        return PROCESSOR.newXsltCompiler().compile(new StreamSource(new StringReader(xsl), "urn:spike:inline"));
    }

    private static String stylesheet(String body) {
        return "<xsl:stylesheet version=\"3.0\" xmlns:xsl=\"" + XSL + "\">"
                + "<xsl:output method=\"text\"/>"
                + "<xsl:template name=\"xsl:initial-template\">" + body + "</xsl:template></xsl:stylesheet>";
    }

    private static String run(String xsl) throws SaxonApiException {
        return serialize(compile(xsl).load30(), null);
    }

    private static void assertRefused(String body) {
        assertThatThrownBy(() -> run(stylesheet(body))).isInstanceOf(SaxonApiException.class);
    }

    private static String serialize(Xslt30Transformer t, XdmNode context) throws SaxonApiException {
        StringWriter out = new StringWriter();
        Serializer s = t.newSerializer(out);
        if (context == null) t.callTemplate(null, s);
        else t.applyTemplates(context, s);
        return out.toString();
    }

    /** Stand-in for SecureXml (T5): DOCTYPE refused, no external entities. */
    private static org.w3c.dom.Document hardenedParse(String xml) throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(true);
        dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        dbf.setXIncludeAware(false);
        dbf.setExpandEntityReferences(false);
        return dbf.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
    }
}
