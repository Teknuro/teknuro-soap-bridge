package com.teknuro.bridge.soap;

import static org.assertj.core.api.Assertions.assertThat;

import com.teknuro.bridge.connector.ConnectorManifest.Fault;
import java.util.List;
import javax.xml.namespace.QName;
import org.junit.jupiter.api.Test;

/** SPEC §5.3, A5: a SOAP Fault's detail element selects the connector's configured status and type, by exact QName. */
class FaultMatcherTest {

    private static final Fault NOT_FOUND = new Fault("{urn:teknuro:test}ThingNotFound", 404, "thing-not-found");
    private static final Fault LOCKED = new Fault("{urn:teknuro:test}ThingLocked", 409, "thing-locked");

    @Test
    void detailElementSelectsItsEntry() {
        assertThat(FaultMatcher.match(List.of(NOT_FOUND, LOCKED), new QName("urn:teknuro:test", "ThingLocked"))).contains(LOCKED);
    }

    @Test
    void sameLocalNameInAnotherNamespaceDoesNotMatch() {
        assertThat(FaultMatcher.match(List.of(NOT_FOUND), new QName("urn:other", "ThingNotFound"))).isEmpty();
    }

    @Test
    void faultWithoutDetailOrOperationWithoutFaultsDoesNotMatch() {
        assertThat(FaultMatcher.match(List.of(NOT_FOUND), null)).isEmpty();
        assertThat(FaultMatcher.match(null, new QName("urn:teknuro:test", "ThingNotFound"))).isEmpty();
    }
}
