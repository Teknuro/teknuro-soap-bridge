package com.teknuro.bridge.testkit;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * The XML attack corpus (CONSTRAINTS C10, SPEC A7). Static attacks live in
 * {@code xml-attacks/<name>.xml}, with {@code ${SECRET_URI}} and {@code ${CANARY_URL}} filled in per test.
 * Attacks that are just "too big" are generated, so the repo holds no multi-MiB fixtures.
 */
public enum XmlAttack {
    XXE_FILE,
    XXE_HTTP,
    PARAMETER_ENTITY,
    BILLION_LAUGHS,
    QUADRATIC_BLOWUP,
    DOCTYPE,
    TOO_DEEP,
    OVERSIZED,
    XINCLUDE;

    /** SPEC §7.1 limits the attacks are sized against. */
    public static final int MAX_DEPTH = 64;
    public static final int MAX_BYTES = 5 * 1024 * 1024;

    public String xml(URI secretFile, String canaryBaseUrl) {
        return switch (this) {
            case QUADRATIC_BLOWUP -> quadraticBlowup();
            case TOO_DEEP -> nested(MAX_DEPTH + 1);
            case OVERSIZED -> "<r>" + "a".repeat(MAX_BYTES) + "</r>";
            default -> resource()
                    .replace("${SECRET_URI}", secretFile.toString())
                    .replace("${CANARY_URL}", canaryBaseUrl);
        };
    }

    /** {@code depth} nested elements: {@code <e><e>…</e></e>}. */
    public static String nested(int depth) {
        return "<e>".repeat(depth) + "</e>".repeat(depth);
    }

    /** One 50k-char entity referenced 50k times: no nesting, 2.5 GB if expanded. */
    private static String quadraticBlowup() {
        int n = 50_000;
        return "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY a \"" + "a".repeat(n) + "\">]><r>"
                + "&a;".repeat(n) + "</r>";
    }

    private String resource() {
        String path = "/xml-attacks/" + name().toLowerCase(Locale.ROOT).replace('_', '-') + ".xml";
        try (InputStream in = XmlAttack.class.getResourceAsStream(path)) {
            if (in == null) throw new IllegalStateException("missing corpus file " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
