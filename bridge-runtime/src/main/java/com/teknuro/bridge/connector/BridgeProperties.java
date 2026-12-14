package com.teknuro.bridge.connector;

import java.net.URI;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Deployment config (SPEC §7.3). Endpoint URLs live here and nowhere else: never in a bundle, never in a
 * request. {@code bridge.endpoints.<endpointRef>.url}, {@code bridge.outbound.allowed-endpoints}.
 */
@ConfigurationProperties("bridge")
public record BridgeProperties(Connector connector, Map<String, Endpoint> endpoints, Outbound outbound) {

    public BridgeProperties {
        endpoints = endpoints == null ? Map.of() : Map.copyOf(endpoints);
        outbound = outbound == null ? new Outbound(List.of()) : outbound;
    }

    public record Connector(String id) {}

    public record Endpoint(URI url) {}

    public record Outbound(List<URI> allowedEndpoints) {

        public Outbound {
            allowedEndpoints = allowedEndpoints == null ? List.of() : List.copyOf(allowedEndpoints);
        }
    }
}
