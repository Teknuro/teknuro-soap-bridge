package com.teknuro.bridge.soap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** SPEC §7.3: the SOAP destination comes only from config, and must exactly match the allowlist. */
class EndpointAllowlistTest {

    private static final String REF = "person-service";

    @Test
    void allowlistedHttpsEndpointResolves() {
        URI url = URI.create("https://soap.example.invalid:8443/person/v1");

        assertThat(resolve(url, List.of(url), Set.of())).isEqualTo(url);
    }

    @Test
    void missingUrlForEndpointRefFails() {
        assertThatThrownBy(() -> EndpointAllowlist.resolve(REF, Map.of(), List.of(), Set.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("person-service")
                .hasMessageContaining("bridge.endpoints.person-service.url");
    }

    @Test
    void endpointNotOnTheAllowlistFailsWithoutNamingTheUrl() {
        URI url = URI.create("https://other.example.invalid/person/v1");

        assertThatThrownBy(() -> resolve(url, List.of(URI.create("https://soap.example.invalid/person/v1")), Set.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("allowed-endpoints")
                .message().doesNotContain("other.example.invalid");
    }

    @Test
    void matchIsExactOnPortAndPath() {
        List<URI> allowed = List.of(URI.create("https://soap.example.invalid/person/v1"));

        assertThatThrownBy(() -> resolve(URI.create("https://soap.example.invalid:8443/person/v1"), allowed, Set.of()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> resolve(URI.create("https://soap.example.invalid/person/v1/admin"), allowed, Set.of()))
                .isInstanceOf(IllegalStateException.class);
        assertThat(resolve(URI.create("https://SOAP.example.invalid:443/person/v1"), allowed, Set.of())).isNotNull();
    }

    @Test
    void httpOnLocalhostIsAllowedOnlyUnderLocalOrTestProfile() {
        URI url = URI.create("http://localhost:8089/soap/person");

        assertThat(resolve(url, List.of(url), Set.of("test"))).isEqualTo(url);
        assertThat(resolve(url, List.of(url), Set.of("local"))).isEqualTo(url);
        assertThatThrownBy(() -> resolve(url, List.of(url), Set.of("prod")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("https");
    }

    @Test
    void httpOnAnotherHostIsRefusedEvenUnderTestProfile() {
        URI url = URI.create("http://soap.example.invalid/person/v1");

        assertThatThrownBy(() -> resolve(url, List.of(url), Set.of("test"))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void credentialsQueryOrFragmentInTheUrlAreRefused() {
        for (String u : List.of("https://user:pw@soap.example.invalid/p", "https://soap.example.invalid/p?x=1", "https://soap.example.invalid/p#f")) {
            URI url = URI.create(u);
            assertThatThrownBy(() -> resolve(url, List.of(url), Set.of()))
                    .isInstanceOf(IllegalStateException.class)
                    .message().doesNotContain("pw");
        }
    }

    private static URI resolve(URI url, List<URI> allowed, Set<String> profiles) {
        return EndpointAllowlist.resolve(REF, Map.of(REF, url), allowed, profiles);
    }
}
