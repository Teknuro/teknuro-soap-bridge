package com.teknuro.bridge.testkit;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Throwaway TLS key material for tests, made at test time with the JDK's {@code keytool} (SPEC §15 #8): nothing is
 * committed and no dependency is added. Stores are PKCS12 with random passwords, in a directory the caller owns.
 */
public final class TestCertificates {

    /** A PKCS12 store on disk and its password. */
    public record Store(Path path, String password) {

        @Override
        public String toString() {
            return "Store[" + path.getFileName() + ", password=***]";
        }
    }

    private TestCertificates() {}

    /** A self-signed EC key pair valid for two days, with these SAN entries (e.g. {@code dns:localhost}, {@code ip:127.0.0.1}). */
    public static Store selfSigned(Path dir, String name, String... subjectAltNames) {
        Store store = new Store(dir.resolve(name + ".p12"), UUID.randomUUID().toString());
        keytool("-genkeypair", "-alias", name, "-keyalg", "EC", "-groupname", "secp256r1", "-validity", "2",
                "-dname", "CN=" + name, "-ext", "SAN=" + String.join(",", subjectAltNames),
                "-storetype", "PKCS12", "-keystore", store.path().toString(),
                "-storepass", store.password(), "-keypass", store.password());
        return store;
    }

    /** A PKCS12 trust store holding the certificates of {@code trusted}. */
    public static Store trustStore(Path dir, String name, Store... trusted) {
        Store store = new Store(dir.resolve(name + ".p12"), UUID.randomUUID().toString());
        for (Store t : trusted) {
            String alias = t.path().getFileName().toString().replace(".p12", "");
            Path cert = dir.resolve(alias + ".crt");
            keytool("-exportcert", "-alias", alias, "-keystore", t.path().toString(), "-storepass", t.password(), "-file", cert.toString());
            keytool("-importcert", "-noprompt", "-alias", alias, "-file", cert.toString(),
                    "-storetype", "PKCS12", "-keystore", store.path().toString(), "-storepass", store.password());
        }
        return store;
    }

    private static void keytool(String... args) {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "keytool").toString());
        command.addAll(List.of(args));
        try {
            Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
            byte[] out = p.getInputStream().readAllBytes();
            if (p.waitFor() != 0) {
                // keytool output names files and aliases, never the passwords passed on the command line
                throw new IllegalStateException("keytool " + args[0] + " failed: " + new String(out).strip());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** A fresh temp directory for one test class's stores. */
    public static Path tempDir() {
        try {
            return Files.createTempDirectory("teknuro-tls-");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
