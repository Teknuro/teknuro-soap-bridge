package com.teknuro.bridge.connector.syntheticperson;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

/**
 * SYNTHETIC EXAMPLE – not derived from any real system.
 * A test-only copy of the synthetic bundle with only {@code id} and timeouts changed (connect 500 ms, receive
 * 1000 ms), written into target/test-classes so timeout tests stay fast. Production has no override switch.
 */
final class FastBundle {

    static final String ID = "synthetic-person-fast";
    static final int CONNECT_MS = 500;
    static final int RECEIVE_MS = 1_000;

    private FastBundle() {}

    /** Copies the real bundle sources into target/test-classes/connector/synthetic-person-fast, rewriting id and timeouts. */
    static synchronized void write() {
        try {
            Path source = Path.of("src/main/resources/connector/synthetic-person");
            Path target = Path.of(FastBundle.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                    .resolve("connector").resolve(ID);
            try (Stream<Path> files = Files.walk(source)) {
                for (Path f : files.toList()) {
                    Path t = target.resolve(source.relativize(f).toString());
                    if (Files.isDirectory(f)) Files.createDirectories(t);
                    else Files.copy(f, t, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
            Path manifest = target.resolve("connector.yaml");
            String original = Files.readString(manifest);
            String fast = original.replace("id: synthetic-person\n", "id: " + ID + "\n")
                    .replace("timeouts: { connectMs: 2000, receiveMs: 10000 }",
                            "timeouts: { connectMs: " + CONNECT_MS + ", receiveMs: " + RECEIVE_MS + " }");
            if (fast.equals(original) || !fast.contains("id: " + ID) || !fast.contains("receiveMs: " + RECEIVE_MS)) {
                throw new IllegalStateException("connector.yaml changed shape; update FastBundle");
            }
            Files.writeString(manifest, fast);
        } catch (IOException | java.net.URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }
}
