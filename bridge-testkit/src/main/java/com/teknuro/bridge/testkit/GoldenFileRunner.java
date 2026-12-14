package com.teknuro.bridge.testkit;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;
import org.apache.xml.security.Init;
import org.apache.xml.security.c14n.Canonicalizer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Compares mapping output with golden files (SPEC §10): XML after C14N (no comments), JSON as parsed trees.
 * A mismatch fails with a diff. Golden files are rewritten only with {@code -Dgolden.update} set to true,
 * locally: never in CI (CONSTRAINTS floor). Golden diffs are reviewed like code.
 */
public final class GoldenFileRunner {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    static {
        Init.init();
    }

    private final Path root;
    private final boolean update;

    /** {@code root} is relative to the module, e.g. {@code src/test/resources/golden/get-person}. */
    public GoldenFileRunner(Path root) {
        this(root, Boolean.getBoolean("golden.update"), System.getenv("CI") != null);
    }

    /** For the runner's own tests: no ambient environment, so they behave the same locally and in CI. */
    GoldenFileRunner(Path root, boolean update) {
        this(root, update, false);
    }

    /** {@code inCi}: update mode is refused there, so CI can never rewrite a golden to match a regression. */
    GoldenFileRunner(Path root, boolean update, boolean inCi) {
        if (update && inCi) throw new IllegalStateException("golden.update is refused in CI");
        this.root = root;
        this.update = update;
    }

    public String read(String relativePath) {
        try {
            return Files.readString(root.resolve(relativePath));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void assertXml(String relativePath, String actualXml) {
        compare(relativePath, c14n(read(relativePath)), c14n(actualXml), actualXml);
    }

    public void assertJson(String relativePath, String actualJson) {
        JsonNode expected = JSON.readTree(read(relativePath));
        JsonNode actual = JSON.readTree(actualJson);
        if (expected.equals(actual)) return; // structural: key order and whitespace don't matter
        compare(relativePath, pretty(expected), pretty(actual), pretty(actual) + "\n");
    }

    private void compare(String relativePath, String expected, String actual, String rewriteWith) {
        if (expected.equals(actual)) return;
        if (update) {
            try {
                Files.writeString(root.resolve(relativePath), rewriteWith);
                return;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        throw new AssertionError("golden mismatch: " + root.resolve(relativePath) + "\n"
                + prefix("- ", expected) + "\n" + prefix("+ ", actual));
    }

    private static String c14n(String xml) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            Canonicalizer.getInstance(Canonicalizer.ALGO_ID_C14N_OMIT_COMMENTS)
                    .canonicalize(xml.strip().getBytes(StandardCharsets.UTF_8), out, true);
            return out.toString(StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new AssertionError("not well-formed XML: " + e.getMessage(), e);
        }
    }

    private static String pretty(JsonNode node) {
        return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(node);
    }

    private static String prefix(String marker, String text) {
        return text.lines().map(l -> marker + l).collect(Collectors.joining("\n"));
    }
}
