package com.teknuro.bridge.connector.syntheticperson;

import static org.assertj.core.api.Assertions.assertThat;

import com.teknuro.bridge.testkit.GoldenFileRunner;
import com.teknuro.bridge.xml.SecureXml;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.ls.DOMImplementationLS;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * SYNTHETIC EXAMPLE – not derived from any real system.
 * T22: the compose mock's WireMock mappings answer with exactly the golden SOAP response payloads, so the local stack
 * and the tests share one source of truth.
 */
class SyntheticPersonMockMappingTest {

    private static final Path MAPPINGS = Path.of("src/test/resources/wiremock/mappings");

    @ParameterizedTest
    @CsvSource({"get-person.json, get-person, found/soap-response.xml, #GetPerson",
                "search-persons.json, search-persons, found/soap-response.xml, #FindPersons"})
    void mappingAnswersTheGoldenPayloadForItsSoapAction(String mapping, String goldenDir, String golden, String soapAction) throws Exception {
        JsonNode m = JsonMapper.builder().build().readTree(Files.readString(MAPPINGS.resolve(mapping)));

        assertThat(m.path("request").path("method").asString()).isEqualTo("POST");
        assertThat(m.path("request").path("url").asString()).isEqualTo("/soap/person");
        assertThat(m.path("request").path("headers").path("SOAPAction").path("contains").asString()).isEqualTo(soapAction);
        assertThat(m.path("response").path("status").asInt()).isEqualTo(200);
        new GoldenFileRunner(Path.of("src/test/resources/golden", goldenDir)).assertXml(golden, payload(m.path("response").path("body").asString()));
    }

    /** The first element inside soap:Body, serialised without an XML declaration. */
    private static String payload(String envelope) {
        Document doc = SecureXml.parse(new ByteArrayInputStream(envelope.getBytes(StandardCharsets.UTF_8)));
        Node n = doc.getElementsByTagNameNS("http://schemas.xmlsoap.org/soap/envelope/", "Body").item(0).getFirstChild();
        while (!(n instanceof Element)) n = n.getNextSibling();
        var serializer = ((DOMImplementationLS) doc.getImplementation()).createLSSerializer();
        serializer.getDomConfig().setParameter("xml-declaration", false);
        return serializer.writeToString(n);
    }
}
