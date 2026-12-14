package com.teknuro.bridge.connector.syntheticperson;

import static org.assertj.core.api.Assertions.assertThat;

import com.teknuro.bridge.connector.BridgeProperties;
import com.teknuro.bridge.connector.ConnectorBundle;
import com.teknuro.bridge.connector.ConnectorBundleLoader;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** SYNTHETIC EXAMPLE – not derived from any real system. The bundle passes the runtime's startup validation. */
class SyntheticPersonBundleTest {

    @Test
    void bundleLoadsAndValidates() {
        URI endpoint = URI.create("https://soap.example.invalid/person/v1");
        BridgeProperties props = new BridgeProperties(
                new BridgeProperties.Connector("synthetic-person"),
                Map.of("person-service", new BridgeProperties.Endpoint(endpoint)),
                new BridgeProperties.Outbound(List.of(endpoint)));

        ConnectorBundle bundle = ConnectorBundleLoader.load(ConnectorBundleLoader.classpathRoot("synthetic-person"), props, Set.of());

        assertThat(bundle.manifest().synthetic()).isTrue();
        assertThat(bundle.manifest().operations()).extracting(op -> op.http().path()).containsExactly("/api/v1/persons/{personId}", "/api/v1/persons/search");
        assertThat(bundle.mappers()).containsOnlyKeys("get-person", "search-persons");
        assertThat(bundle.endpoint()).isEqualTo(endpoint);
    }
}
