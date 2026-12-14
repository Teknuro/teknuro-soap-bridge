package com.teknuro.bridge.connector.syntheticperson;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

/**
 * SYNTHETIC EXAMPLE – not derived from any real system.
 * Test-only copies of the synthetic bundle, written into target/test-classes: {@link #ID} changes only the id
 * and timeouts (connect 500 ms, receive 1000 ms) so timeout tests stay fast; {@link #copyAs} serves other
 * deliberately altered copies. Production has no override switch.
 */
final class FastBundle {

    static final String ID = "synthetic-person-fast";
    static final int CONNECT_MS = 500;
    static final int RECEIVE_MS = 1_000;

    private FastBundle() {}

    /** Writes the short-timeout copy {@link #ID}. */
    static synchronized void write() {
        edit(copyAs(ID), "connector.yaml", m -> m.replace("timeouts: { connectMs: 2000, receiveMs: 10000 }",
                "timeouts: { connectMs: " + CONNECT_MS + ", receiveMs: " + RECEIVE_MS + " }"));
    }

    /**
     * Copies the real bundle sources into target/test-classes/connector/{@code id} with the manifest id rewritten,
     * so a test can boot it as {@code bridge.connector.id=id}. Returns the copy's directory.
     */
    static synchronized Path copyAs(String id) {
        try {
            Path source = Path.of("src/main/resources/connector/synthetic-person");
            Path target = Path.of(FastBundle.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                    .resolve("connector").resolve(id);
            try (Stream<Path> files = Files.walk(source)) {
                for (Path f : files.toList()) {
                    Path t = target.resolve(source.relativize(f).toString());
                    if (Files.isDirectory(f)) Files.createDirectories(t);
                    else Files.copy(f, t, StandardCopyOption.REPLACE_EXISTING);
                }
            }
            edit(target, "connector.yaml", m -> m.replace("id: synthetic-person\n", "id: " + id + "\n"));
            return target;
        } catch (IOException | URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Rewrites one file of a copy; fails loudly if the edit changes nothing, so a moved source can't go unnoticed. */
    static void edit(Path copy, String file, UnaryOperator<String> change) {
        try {
            Path f = copy.resolve(file);
            String original = Files.readString(f);
            String changed = change.apply(original);
            if (changed.equals(original)) throw new IllegalStateException(file + " changed shape; update FastBundle");
            Files.writeString(f, changed);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
