package com.teknuro.bridge.connector.syntheticperson;

import com.teknuro.bridge.mapping.XsltMapper;
import com.teknuro.bridge.testkit.GoldenFileRunner;
import com.teknuro.bridge.xml.SecureXml;
import java.io.ByteArrayInputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.w3c.dom.Document;

/**
 * SYNTHETIC EXAMPLE – not derived from any real system.
 * SPEC A2, §9.1 item 2: the get-person and search-persons mappings against the golden files (C4 GoldenTest).
 */
class SyntheticPersonGoldenTest {

    private static final String BUNDLE = "/connector/synthetic-person/";

    private final GoldenFileRunner golden = new GoldenFileRunner(Path.of("src/test/resources/golden/get-person"));
    private final XsltMapper mapper = new XsltMapper(
            SecureXml.newProcessor(), bundle("xslt/get-person.request.xsl"), bundle("xslt/get-person.response.xsl"));

    @Test
    void mappingInputForFoundEqualsGolden() {
        golden.assertJson("found/request.json",
                XsltMapper.mappingInput("get-person", Map.of("personId", "P000123"), Map.of(), null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"found", "not-found"})
    void requestMappingEqualsGoldenAndValidatesAgainstTheXsd(String goldenCase) {
        String payload = mapper.toSoapPayload(golden.read(goldenCase + "/request.json"));

        golden.assertXml(goldenCase + "/soap-request.xml", payload);
        SecureXml.validate(SecureXml.schema(bundle("xsd/person.xsd")), parse(payload));
    }

    @Test
    void responseMappingForFoundEqualsGolden() {
        Document soapResponse = parse(golden.read("found/soap-response.xml"));

        golden.assertJson("found/response.json", mapper.toJson(soapResponse));
    }

    private final GoldenFileRunner searchGolden = new GoldenFileRunner(Path.of("src/test/resources/golden/search-persons"));
    private final XsltMapper searchMapper = new XsltMapper(
            SecureXml.newProcessor(), bundle("xslt/search-persons.request.xsl"), bundle("xslt/search-persons.response.xsl"));

    @Test
    void searchMappingInputForFoundEqualsGolden() {
        var body = tools.jackson.databind.json.JsonMapper.builder().build().readTree("{\"familyName\":\"Example\",\"dateOfBirth\":\"1990-01-31\"}");

        searchGolden.assertJson("found/request.json", XsltMapper.mappingInput("search-persons", Map.of(), Map.of(), body));
    }

    @ParameterizedTest
    @ValueSource(strings = {"found", "empty"})
    void searchRequestMappingEqualsGoldenAndValidatesAgainstTheXsd(String goldenCase) {
        String payload = searchMapper.toSoapPayload(searchGolden.read(goldenCase + "/request.json"));

        searchGolden.assertXml(goldenCase + "/soap-request.xml", payload);
        SecureXml.validate(SecureXml.schema(bundle("xsd/person.xsd")), parse(payload));
    }

    @ParameterizedTest
    @ValueSource(strings = {"found", "empty"})
    void searchResponseMappingEqualsGolden(String goldenCase) {
        Document soapResponse = parse(searchGolden.read(goldenCase + "/soap-response.xml"));
        SecureXml.validate(SecureXml.schema(bundle("xsd/person.xsd")), soapResponse);

        searchGolden.assertJson(goldenCase + "/response.json", searchMapper.toJson(soapResponse));
    }

    private static Document parse(String xml) {
        return SecureXml.parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    private static URL bundle(String path) {
        return SyntheticPersonGoldenTest.class.getResource(BUNDLE + path);
    }
}
