package com.teknuro.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

/** SPEC §5.1 fail-fast: a bundle that doesn't validate stops the application from starting. */
class BridgeStartupTest {

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(WebMvcAutoConfiguration.class))
            .withUserConfiguration(BridgeConfiguration.class)
            .withPropertyValues(
                    "bridge.connector.id=test-bundle",
                    "bridge.endpoints.test-service.url=https://soap.example.invalid/things/v1");

    @Test
    void startsWithAValidBundleAndAllowlistedEndpoint() {
        runner.withPropertyValues("bridge.outbound.allowed-endpoints[0]=https://soap.example.invalid/things/v1")
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(BridgePipeline.class));
    }

    @Test
    void endpointMissingFromTheAllowlistStopsStartup() {
        runner.withPropertyValues("bridge.outbound.allowed-endpoints[0]=https://other.example.invalid/things/v1")
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .rootCause().hasMessageContaining("not on bridge.outbound.allowed-endpoints"));
    }

    @Test
    void unknownConnectorIdStopsStartup() {
        runner.withPropertyValues("bridge.connector.id=no-such-bundle")
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .rootCause().hasMessageContaining("no connector bundle 'no-such-bundle'"));
    }
}
