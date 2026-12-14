package com.teknuro.bridge.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** SPEC §5.1 startup validation (the slice subset): a broken bundle refuses to load, with a clear message. */
class ConnectorBundleLoaderTest {

    private static final URI ENDPOINT = URI.create("https://soap.example.invalid/things/v1");
    private static final BridgeProperties PROPS = new BridgeProperties(
            new BridgeProperties.Connector("test-bundle"),
            Map.of("test-service", new BridgeProperties.Endpoint(ENDPOINT)),
            new BridgeProperties.Outbound(List.of(ENDPOINT)));

    @TempDir
    Path bundle;

    @BeforeEach
    void copyValidBundle() throws Exception {
        Path source = Path.of(ConnectorBundleLoader.classpathRoot("test-bundle").toURI());
        try (Stream<Path> files = Files.walk(source)) {
            for (Path f : files.toList()) {
                Path target = bundle.resolve(source.relativize(f).toString());
                if (Files.isDirectory(f)) Files.createDirectories(target);
                else Files.copy(f, target);
            }
        }
    }

    @Test
    void validBundleLoadsFromTheClasspath() {
        ConnectorBundle loaded = ConnectorBundleLoader.load(ConnectorBundleLoader.classpathRoot("test-bundle"), PROPS, Set.of());

        assertThat(loaded.manifest().id()).isEqualTo("test-bundle");
        assertThat(loaded.manifest().operations()).hasSize(1);
        assertThat(loaded.mappers()).containsOnlyKeys("get-thing");
        assertThat(loaded.schema()).isNotNull();
        assertThat(loaded.endpoint()).isEqualTo(ENDPOINT);
    }

    @Test
    void missingFileFailsNamingTheFile() throws Exception {
        Files.delete(bundle.resolve("xslt/get-thing.response.xsl"));

        assertLoadFails("xslt/get-thing.response.xsl");
    }

    @Test
    void brokenXsltFails() throws Exception {
        Files.writeString(bundle.resolve("xslt/get-thing.request.xsl"), "<xsl:stylesheet version=\"3.0\" xmlns:xsl=\"http://www.w3.org/1999/XSL/Transform\"><xsl:bogus/></xsl:stylesheet>");

        assertLoadFails("get-thing.request.xsl");
    }

    @Test
    void brokenXsdFails() throws Exception {
        Files.writeString(bundle.resolve("xsd/test.xsd"), "<xs:schema xmlns:xs=\"http://www.w3.org/2001/XMLSchema\"><xs:element/></xs:schema>");

        assertLoadFails("xsd/test.xsd");
    }

    @Test
    void moreThanTwoOperationsFail() throws Exception {
        String op = operationYaml();
        manifest(m -> m + op.replace("get-thing\n", "op-2\n").replace("{thingId}", "{a}")
                + op.replace("get-thing\n", "op-3\n").replace("{thingId}", "{b}"));

        assertLoadFails("at most 2 operations");
    }

    @Test
    void duplicateRouteFails() throws Exception {
        String op = operationYaml();
        manifest(m -> m + op.replace("get-thing\n", "get-thing-again\n"));

        assertLoadFails("GET /api/v1/things/{thingId}");
    }

    @Test
    void wrongConnectorIdFails() throws Exception {
        manifest(m -> m.replace("id: test-bundle", "id: other-bundle"));

        assertLoadFails("other-bundle");
    }

    @Test
    void unknownManifestFieldFails() throws Exception {
        manifest(m -> m.replace("synthetic: true", "synthetic: true\nendpointUrl: https://evil.example.invalid"));

        assertLoadFails("connector.yaml");
    }

    @Test
    void pathOutsideTheBundleFails() throws Exception {
        manifest(m -> m.replace("wsdl: wsdl/test.wsdl", "wsdl: ../../etc/passwd"));

        assertLoadFails("outside the bundle");
    }

    @Test
    void faultWithBadMatchQNameFails() throws Exception {
        manifest(m -> m.replace("    timeouts:", "    faults:\n      - { match: ThingNotFound, status: 404, type: thing-not-found }\n    timeouts:"));

        assertLoadFails("faults[0].match");
    }

    @Test
    void faultWithNonErrorStatusFails() throws Exception {
        manifest(m -> m.replace("    timeouts:", "    faults:\n      - { match: \"{urn:teknuro:test}ThingNotFound\", status: 200, type: thing-not-found }\n    timeouts:"));

        assertLoadFails("faults[0].status");
    }

    @Test
    void faultWithBadTypeFails() throws Exception {
        manifest(m -> m.replace("    timeouts:", "    faults:\n      - { match: \"{urn:teknuro:test}ThingNotFound\", status: 404, type: \"Not Found!\" }\n    timeouts:"));

        assertLoadFails("faults[0].type");
    }

    @Test
    void endpointProblemsFailTheLoad() throws Exception {
        BridgeProperties noUrl = new BridgeProperties(PROPS.connector(), Map.of(), PROPS.outbound());

        assertThatThrownBy(() -> ConnectorBundleLoader.load(bundle.toUri().toURL(), noUrl, Set.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("test-service");
    }

    // --- helpers ---

    private void assertLoadFails(String expectedInMessage) throws Exception {
        URL root = bundle.toUri().toURL();
        assertThatThrownBy(() -> ConnectorBundleLoader.load(root, PROPS, Set.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(expectedInMessage);
    }

    private String operationYaml() throws IOException {
        String m = Files.readString(bundle.resolve("connector.yaml"));
        return m.substring(m.indexOf("  - id: get-thing"), m.indexOf("security:"));
    }

    private void manifest(java.util.function.UnaryOperator<String> edit) throws IOException {
        Path f = bundle.resolve("connector.yaml");
        String m = Files.readString(f);
        String ops = m.substring(0, m.indexOf("security:"));
        String rest = m.substring(m.indexOf("security:"));
        Files.writeString(f, edit.apply(ops) + rest);
    }
}
