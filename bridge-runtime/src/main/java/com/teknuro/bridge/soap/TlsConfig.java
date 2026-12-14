package com.teknuro.bridge.soap;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.TrustManagerFactory;
import org.apache.cxf.configuration.jsse.TLSClientParameters;

/**
 * SPEC §7.4: builds the conduit's TLS settings from {@link TlsProperties}. Hostname verification stays on: there is
 * no setting that turns it off ({@code disableCNCheck} is never set). The protocol is left to the JDK, which enables
 * TLS 1.3 and 1.2 and disables 1.0/1.1 ({@code jdk.tls.disabledAlgorithms}). {@code secureSocketProtocol} is not
 * set: CXF's java.net.http conduit passes it on as the only allowed protocol, and "TLS" is refused there (T19).
 */
final class TlsConfig {

    private TlsConfig() {}

    /** {@code null} when no store is configured: the JDK's default trust store and no client certificate. */
    static TLSClientParameters clientParameters(TlsProperties tls) {
        if (tls == null || (tls.truststore() == null && tls.keystore() == null)) return null;
        TLSClientParameters params = new TLSClientParameters();
        try {
            if (tls.truststore() != null) {
                TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
                tmf.init(load(tls.truststore(), "bridge.tls.truststore"));
                params.setTrustManagers(tmf.getTrustManagers());
            }
            if (tls.keystore() != null) {
                KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
                kmf.init(load(tls.keystore(), "bridge.tls.keystore"), tls.keystore().password().toCharArray());
                params.setKeyManagers(kmf.getKeyManagers());
            }
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("TLS stores could not be initialised");
        }
        return params;
    }

    /** Errors name the setting, never the path or password, and keep no cause (its message can quote either). */
    private static KeyStore load(TlsProperties.Store store, String setting) {
        if (store.path() == null || store.password() == null) {
            throw new IllegalStateException(setting + ".path and .password are required");
        }
        try (InputStream in = Files.newInputStream(Path.of(store.path()))) {
            KeyStore ks = KeyStore.getInstance(store.type() == null ? "PKCS12" : store.type());
            ks.load(in, store.password().toCharArray());
            return ks;
        } catch (IOException | GeneralSecurityException | InvalidPathException e) {
            throw new IllegalStateException(setting + " could not be opened (check its path, type and password)");
        }
    }
}
