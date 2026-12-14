package com.teknuro.bridge.xml;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.teknuro.bridge.testkit.XmlAttack;
import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import javax.xml.validation.Schema;
import net.sf.saxon.lib.Feature;
import net.sf.saxon.s9api.Processor;
import net.sf.saxon.s9api.SaxonApiException;
import net.sf.saxon.s9api.Serializer;
import net.sf.saxon.s9api.Xslt30Transformer;
import net.sf.saxon.s9api.XsltExecutable;
import org.apache.cxf.Bus;
import org.apache.cxf.BusFactory;
import org.apache.cxf.staxutils.StaxUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.w3c.dom.Document;

/**
 * SPEC §7.1, A7, CONSTRAINTS C10: every XML attack is refused by {@link SecureXml}, quickly, without
 * reading the secret file and without a single request to the canary server.
 */
class XmlSecurityTest {

    private static final String XSL = "http://www.w3.org/1999/XSL/Transform";
    private static final String SECRET = "s3cr3t-canary-7f1c";

    @RegisterExtension
    static WireMockExtension canary = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    @TempDir
    Path tmp;

    private Path secretFile;

    @BeforeEach
    void writeSecret() throws Exception {
        secretFile = Files.writeString(tmp.resolve("secret.xml"), "<s>" + SECRET + "</s>");
    }

    @AfterEach
    void noRequestLeft() {
        assertThat(canary.getAllServeEvents()).isEmpty();
    }

    // --- parsing: the C10 corpus ---

    @ParameterizedTest
    @EnumSource(value = XmlAttack.class, mode = EnumSource.Mode.EXCLUDE, names = "XINCLUDE")
    void attackIsRejectedQuicklyWithoutLeakingTheSecret(XmlAttack attack) {
        byte[] xml = attack.xml(secretFile.toUri(), canary.baseUrl()).getBytes(StandardCharsets.UTF_8);

        assertTimeoutPreemptively(Duration.ofSeconds(2), () ->
                assertThatThrownBy(() -> SecureXml.parse(new ByteArrayInputStream(xml)))
                        .isInstanceOf(XmlRejectedException.class)
                        .hasNoCause()
                        .message().doesNotContain(SECRET));
    }

    @Test
    void xincludeIsNotProcessed() throws Exception {
        byte[] xml = XmlAttack.XINCLUDE.xml(secretFile.toUri(), canary.baseUrl()).getBytes(StandardCharsets.UTF_8);

        Document doc = assertTimeoutPreemptively(Duration.ofSeconds(2), () -> SecureXml.parse(new ByteArrayInputStream(xml)));

        assertThat(doc.getDocumentElement().getTextContent()).doesNotContain(SECRET);
        assertThat(doc.getElementsByTagNameNS("http://www.w3.org/2001/XInclude", "include").getLength()).isEqualTo(2);
    }

    @Test
    void plainNamespacedDocumentParses() {
        Document doc = parse("<p:Person xmlns:p=\"urn:teknuro:test\"><p:id>P000123</p:id></p:Person>");

        assertThat(doc.getDocumentElement().getNamespaceURI()).isEqualTo("urn:teknuro:test");
        assertThat(doc.getDocumentElement().getLocalName()).isEqualTo("Person");
    }

    @Test
    void depthLimitIsExactly64() {
        assertThat(parse(XmlAttack.nested(XmlAttack.MAX_DEPTH))).isNotNull();
        assertThatThrownBy(() -> parse(XmlAttack.nested(XmlAttack.MAX_DEPTH + 1))).isInstanceOf(XmlRejectedException.class);
    }

    // --- XSD: bundle-only resolution, validation without payload in the error ---

    @Test
    void schemaIncludesFromTheBundleAndValidates() {
        Schema schema = SecureXml.schema(resource("/xml/root.xsd"));

        SecureXml.validate(schema, parse("<p:Person xmlns:p=\"urn:teknuro:test\"><p:id>P000123</p:id></p:Person>"));
        assertThatThrownBy(() -> SecureXml.validate(schema,
                        parse("<p:Person xmlns:p=\"urn:teknuro:test\"><p:id>" + SECRET + "</p:id></p:Person>")))
                .isInstanceOf(XmlRejectedException.class)
                .hasNoCause()
                .message().doesNotContain(SECRET);
    }

    @Test
    void schemaImportFromUrlIsRefused() throws Exception {
        Path xsd = Files.writeString(tmp.resolve("import-http.xsd"),
                "<xs:schema xmlns:xs=\"http://www.w3.org/2001/XMLSchema\" targetNamespace=\"urn:teknuro:test\">"
                        + "<xs:import namespace=\"urn:evil\" schemaLocation=\"" + canary.baseUrl() + "/evil.xsd\"/></xs:schema>");

        assertThatThrownBy(() -> SecureXml.schema(xsd.toUri().toURL())).isInstanceOf(XmlRejectedException.class);
    }

    @Test
    void schemaIncludeOutsideTheBundleDirectoryIsRefused() {
        assertThatThrownBy(() -> SecureXml.schema(resource("/xml/include-parent.xsd")))
                .isInstanceOf(XmlRejectedException.class);
    }

    // --- Saxon lockdown (ADR-0003), ported from SaxonSpikeTest to SecureXml's Processor ---

    @Test
    void processorHasAllFiveLockdownSettings() {
        Processor p = SecureXml.newProcessor();

        assertThat(p.getConfigurationProperty(Feature.ALLOW_EXTERNAL_FUNCTIONS)).isFalse();
        assertThat(p.getConfigurationProperty(Feature.DISABLE_XSL_EVALUATE)).isTrue();
        assertThat(p.getConfigurationProperty(Feature.ALLOWED_PROTOCOLS)).isEmpty();
        assertThat(p.getUnderlyingConfiguration().getResourceResolver()).isSameAs(SecureXml.DENY_ALL_RESOURCES);
        assertThat(p.getConfigurationProperty(Feature.ENVIRONMENT_VARIABLE_RESOLVER)).isSameAs(SecureXml.NO_ENVIRONMENT);
    }

    @Test
    void stylesheetDocOnFileIsRefused() {
        assertStylesheetRefused("<xsl:sequence select=\"string(doc('" + secretFile.toUri() + "'))\"/>");
    }

    @Test
    void stylesheetDocOnHttpIsRefused() {
        assertStylesheetRefused("<xsl:sequence select=\"string(doc('" + canary.baseUrl() + "/doc'))\"/>");
    }

    @Test
    void stylesheetUnparsedTextIsRefused() {
        assertStylesheetRefused("<xsl:sequence select=\"unparsed-text('" + secretFile.toUri() + "')\"/>");
        assertStylesheetRefused("<xsl:sequence select=\"unparsed-text('" + canary.baseUrl() + "/txt')\"/>");
    }

    @Test
    void stylesheetCollectionIsRefused() {
        assertStylesheetRefused("<xsl:sequence select=\"count(collection('" + tmp.toUri() + "?select=*.xml'))\"/>");
    }

    @Test
    void stylesheetXslEvaluateIsRefused() {
        assertStylesheetRefused("<xsl:evaluate xpath=\"'1+1'\"/>");
    }

    @Test
    void stylesheetResultDocumentWritesNoFile() {
        Path target = tmp.resolve("written.txt");
        assertStylesheetRefused("<xsl:result-document href=\"" + target.toUri() + "\" method=\"text\">x</xsl:result-document>");
        assertThat(Files.exists(target)).isFalse();
    }

    @Test
    void stylesheetSeesNoEnvironmentVariables() throws Exception {
        String out = run(stylesheet(
                "<xsl:sequence select=\"string-join(available-environment-variables(), ',') || '|' || environment-variable('PATH')\"/>"));

        assertThat(out).isEqualTo("|");
    }

    @Test
    void stylesheetImportFromUrlIsRefused() {
        String xsl = "<xsl:stylesheet version=\"3.0\" xmlns:xsl=\"" + XSL + "\">"
                + "<xsl:import href=\"" + canary.baseUrl() + "/evil.xsl\"/>"
                + "<xsl:template name=\"xsl:initial-template\"/></xsl:stylesheet>";

        assertThatThrownBy(() -> compile(xsl)).isInstanceOf(SaxonApiException.class);
    }

    // --- CXF's own StAX parsing (SPEC §7.1 limits as bus properties) ---

    @Test
    void cxfStaxLimitsAreSetOnTheBus() {
        Bus bus = BusFactory.newInstance().createBus();
        try {
            SecureXml.applyStaxLimits(bus);

            assertThat(bus.getProperty(StaxUtils.MAX_ELEMENT_DEPTH)).isEqualTo(64);
            assertThat(bus.getProperty(StaxUtils.MAX_CHILD_ELEMENTS)).isEqualTo(10_000);
            assertThat(bus.getProperty(StaxUtils.MAX_ATTRIBUTE_COUNT)).isEqualTo(100);
            assertThat(bus.getProperty(StaxUtils.MAX_TEXT_LENGTH)).isEqualTo(1024 * 1024);
            assertThat(bus.getProperty(StaxUtils.MAX_XML_CHARACTERS)).isEqualTo(5L * 1024 * 1024);
        } finally {
            bus.shutdown(true);
        }
    }

    // --- helpers ---

    private static Document parse(String xml) {
        return SecureXml.parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    private static URL resource(String path) {
        return XmlSecurityTest.class.getResource(path);
    }

    private static final Processor PROCESSOR = SecureXml.newProcessor();

    private static XsltExecutable compile(String xsl) throws SaxonApiException {
        return PROCESSOR.newXsltCompiler().compile(new javax.xml.transform.stream.StreamSource(new StringReader(xsl), "urn:test:inline"));
    }

    private static String stylesheet(String body) {
        return "<xsl:stylesheet version=\"3.0\" xmlns:xsl=\"" + XSL + "\"><xsl:output method=\"text\"/>"
                + "<xsl:template name=\"xsl:initial-template\">" + body + "</xsl:template></xsl:stylesheet>";
    }

    private static String run(String xsl) throws SaxonApiException {
        Xslt30Transformer t = compile(xsl).load30();
        StringWriter out = new StringWriter();
        Serializer s = t.newSerializer(out);
        t.callTemplate(null, s);
        return out.toString();
    }

    private static void assertStylesheetRefused(String body) {
        assertThatThrownBy(() -> run(stylesheet(body))).isInstanceOf(SaxonApiException.class);
    }
}
