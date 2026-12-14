package com.teknuro.bridge.soap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.teknuro.bridge.testkit.TestCertificates;
import java.nio.file.Path;
import org.apache.cxf.configuration.jsse.TLSClientParameters;
import org.junit.jupiter.api.Test;

/** SPEC §7.4: stores from config; hostname checks stay on; a store that can't be opened fails startup without naming path or password. */
class TlsConfigTest {

    private static final Path DIR = TestCertificates.tempDir();
    private static final TestCertificates.Store SERVER = TestCertificates.selfSigned(DIR, "server", "dns:localhost");
    private static final TestCertificates.Store TRUST = TestCertificates.trustStore(DIR, "trust", SERVER);

    @Test
    void noStoresMeansJdkDefaults() {
        assertThat(TlsConfig.clientParameters(new TlsProperties(null, null))).isNull();
    }

    @Test
    void truststoreAndKeystoreAreLoadedAndHostnameChecksStayOn() {
        TLSClientParameters p = TlsConfig.clientParameters(new TlsProperties(store(TRUST), store(SERVER)));

        assertThat(p.getTrustManagers()).isNotEmpty();
        assertThat(p.getKeyManagers()).isNotEmpty();
        assertThat(p.isDisableCNCheck()).isFalse();
        assertThat(p.isUseHttpsURLConnectionDefaultHostnameVerifier()).isFalse();
    }

    @Test
    void missingStoreFailsNamingTheSettingButNotThePathOrPassword() {
        TlsProperties.Store missing = new TlsProperties.Store(DIR.resolve("nope.p12").toString(), "secretPw123", null);

        assertThatThrownBy(() -> TlsConfig.clientParameters(new TlsProperties(missing, null)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("bridge.tls.truststore")
                .hasNoCause()
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("nope.p12").doesNotContain("secretPw123").doesNotContain(DIR.toString()));
    }

    @Test
    void wrongPasswordFailsWithoutEchoingIt() {
        TlsProperties.Store wrong = new TlsProperties.Store(SERVER.path().toString(), "wrongPw456", null);

        assertThatThrownBy(() -> TlsConfig.clientParameters(new TlsProperties(null, wrong)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("bridge.tls.keystore")
                .hasNoCause()
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("wrongPw456").doesNotContain(DIR.toString()));
    }

    @Test
    void toStringMasksPasswords() {
        TlsProperties props = new TlsProperties(store(TRUST), store(SERVER));

        assertThat(props.toString()).doesNotContain(TRUST.password()).doesNotContain(SERVER.password());
    }

    private static TlsProperties.Store store(TestCertificates.Store s) {
        return new TlsProperties.Store(s.path().toString(), s.password(), "PKCS12");
    }
}
