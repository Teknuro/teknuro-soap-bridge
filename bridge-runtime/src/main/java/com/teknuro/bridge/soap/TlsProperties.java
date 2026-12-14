package com.teknuro.bridge.soap;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * SPEC §7.4: {@code bridge.tls.truststore.*} and the optional {@code bridge.tls.keystore.*} (mTLS). Passwords come
 * from the environment or a mounted file (Spring config tree), never from the image or the repo.
 */
@ConfigurationProperties("bridge.tls")
public record TlsProperties(Store truststore, Store keystore) {

    /** A key or trust store file; {@code type} defaults to PKCS12. */
    public record Store(String path, String password, String type) {

        @Override
        public String toString() {
            return "Store[type=" + type + ", password=***]";
        }
    }
}
