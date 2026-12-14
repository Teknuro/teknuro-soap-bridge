package com.teknuro.bridge.soap;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Resolves an {@code endpointRef} to its configured URL and checks it against the allowlist (SPEC §7.3).
 * Messages name the ref and the config key, never the URL: it may carry an internal hostname.
 */
public final class EndpointAllowlist {

    private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "host.docker.internal");
    private static final Set<String> HTTP_PROFILES = Set.of("local", "test");

    private EndpointAllowlist() {}

    public static URI resolve(String endpointRef, Map<String, URI> endpoints, List<URI> allowed, Set<String> activeProfiles) {
        URI url = endpoints.get(endpointRef);
        if (url == null) {
            throw new IllegalStateException("endpointRef '" + endpointRef + "' has no URL: set bridge.endpoints." + endpointRef + ".url");
        }
        String scheme = lower(url.getScheme());
        String host = lower(url.getHost());
        if (host == null || url.getRawUserInfo() != null || url.getRawQuery() != null || url.getRawFragment() != null) {
            throw new IllegalStateException("endpoint for '" + endpointRef + "' must be a plain URL: host, no credentials, query or fragment");
        }
        boolean httpAllowed = "http".equals(scheme) && LOOPBACK.contains(host)
                && activeProfiles.stream().anyMatch(HTTP_PROFILES::contains);
        if (!"https".equals(scheme) && !httpAllowed) {
            throw new IllegalStateException("endpoint for '" + endpointRef + "' must use https (http only for localhost under the local or test profile)");
        }
        if (allowed.stream().noneMatch(a -> sameEndpoint(a, url))) {
            throw new IllegalStateException("endpoint for '" + endpointRef + "' is not on bridge.outbound.allowed-endpoints");
        }
        return url;
    }

    /** Exact match on scheme, host, port and path (SPEC §7.3); scheme and host case-insensitive, default ports filled in. */
    private static boolean sameEndpoint(URI a, URI b) {
        return Objects.equals(lower(a.getScheme()), lower(b.getScheme()))
                && Objects.equals(lower(a.getHost()), lower(b.getHost()))
                && port(a) == port(b)
                && Objects.equals(a.getRawPath(), b.getRawPath())
                && a.getRawQuery() == null && a.getRawUserInfo() == null;
    }

    private static int port(URI u) {
        if (u.getPort() != -1) return u.getPort();
        return "https".equalsIgnoreCase(u.getScheme()) ? 443 : 80;
    }

    private static String lower(String s) {
        return s == null ? null : s.toLowerCase(Locale.ROOT);
    }
}
