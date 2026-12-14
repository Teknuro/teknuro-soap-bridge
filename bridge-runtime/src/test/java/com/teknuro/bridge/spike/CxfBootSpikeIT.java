package com.teknuro.bridge.spike;

import static org.assertj.core.api.Assertions.assertThat;

import com.teknuro.bridge.BridgeApplication;
import jakarta.xml.ws.BindingProvider;
import jakarta.xml.ws.Dispatch;
import jakarta.xml.ws.Service;
import jakarta.xml.ws.soap.SOAPBinding;
import jakarta.xml.ws.spi.Provider;
import java.util.Map;
import javax.xml.namespace.QName;
import javax.xml.transform.Source;
import org.apache.cxf.Bus;
import org.apache.cxf.BusFactory;
import org.apache.cxf.jaxws.DispatchImpl;
import org.apache.cxf.version.Version;
import org.apache.cxf.ws.security.wss4j.WSS4JOutInterceptor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootVersion;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.SpringVersion;

/**
 * Spike 1 (tasks/todo.md T1, SPEC §14): CXF 4.2.5 client modules run inside a Spring Boot 4.2 context.
 * Kept as a regression test so a version bump that breaks the stack fails the build.
 * MOCK web environment: no port is bound.
 */
// Since T10 the app loads a connector bundle at startup: boot it with the runtime's test fixture.
@SpringBootTest(properties = {
    "bridge.connector.id=test-bundle",
    "bridge.endpoints.test-service.url=https://soap.example.invalid/things/v1",
    "bridge.outbound.allowed-endpoints[0]=https://soap.example.invalid/things/v1"
})
class CxfBootSpikeIT {

    private static final String NS = "urn:teknuro:spike";

    @Autowired
    private ApplicationContext context;

    @Test
    void bootContextStartsOnSpringBoot42AndSpringFramework71() {
        assertThat(context.getBean(BridgeApplication.class)).isNotNull();
        assertThat(SpringBootVersion.getVersion()).startsWith("4.2.");
        assertThat(SpringVersion.getVersion()).startsWith("7.1.");
    }

    @Test
    void cxf425IsTheJakartaXmlWsProvider() {
        assertThat(Version.getCurrentVersion()).isEqualTo("4.2.5");
        assertThat(Provider.provider().getClass().getName()).startsWith("org.apache.cxf.");
    }

    @Test
    void createsPayloadModeDispatchOnACxfBus() {
        Bus bus = BusFactory.newInstance().createBus();
        BusFactory.setThreadDefaultBus(bus);
        try {
            QName serviceName = new QName(NS, "EchoService");
            QName portName = new QName(NS, "EchoPort");
            Service service = Service.create(serviceName);
            service.addPort(portName, SOAPBinding.SOAP11HTTP_BINDING, "http://localhost:9/echo");

            Dispatch<Source> dispatch = service.createDispatch(portName, Source.class, Service.Mode.PAYLOAD);

            assertThat(((BindingProvider) dispatch).getBinding()).isInstanceOf(SOAPBinding.class);
            assertThat(((DispatchImpl<?>) dispatch).getClient().getBus()).isSameAs(bus);
        } finally {
            BusFactory.setThreadDefaultBus(null);
            bus.shutdown(true);
        }
    }

    @Test
    void wss4jOutInterceptorLoadsForUsernameToken() {
        var interceptor = new WSS4JOutInterceptor(Map.of("action", "UsernameToken"));

        assertThat(interceptor.getProperties()).containsEntry("action", "UsernameToken");
    }

    /** Checkpoint A decision: UsernameToken needs no SAML, so OpenSAML is excluded from cxf-rt-ws-security. */
    @Test
    void openSamlIsNotOnTheClasspath() {
        assertThat(isPresent("org.opensaml.core.config.InitializationService")).isFalse();
        assertThat(isPresent("net.shibboleth.shared.component.InitializableComponent")).isFalse();
    }

    private static boolean isPresent(String className) {
        try {
            Class.forName(className, false, CxfBootSpikeIT.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }
}
