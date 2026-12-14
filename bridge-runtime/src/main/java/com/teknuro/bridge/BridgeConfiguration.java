package com.teknuro.bridge;

import com.teknuro.bridge.connector.BridgeProperties;
import com.teknuro.bridge.connector.ConnectorBundle;
import com.teknuro.bridge.connector.ConnectorBundleLoader;
import com.teknuro.bridge.http.CorrelationIdFilter;
import com.teknuro.bridge.http.OperationRouter;
import com.teknuro.bridge.soap.SoapInvoker;
import com.teknuro.bridge.soap.WsSecurityCredentials;
import java.util.Set;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** Loads the one connector bundle at startup (fail-fast, SPEC §5.1) and wires the pipeline and its routes. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({BridgeProperties.class, WsSecurityCredentials.class})
public class BridgeConfiguration {

    @Bean
    ConnectorBundle connectorBundle(BridgeProperties props, Environment env) {
        String id = props.connector() == null ? null : props.connector().id();
        return ConnectorBundleLoader.load(ConnectorBundleLoader.classpathRoot(id), props, Set.of(env.getActiveProfiles()));
    }

    @Bean(destroyMethod = "close")
    SoapInvoker soapInvoker(ConnectorBundle bundle, WsSecurityCredentials credentials) {
        return new SoapInvoker(bundle, credentials);
    }

    @Bean
    BridgePipeline bridgePipeline(ConnectorBundle bundle, SoapInvoker invoker) {
        return new BridgePipeline(bundle.mappers(), bundle.validator(), invoker);
    }

    /** Routes come from the manifest only; the router never sees the endpoint (SPEC §7.3). */
    @Bean
    OperationRouter operationRouter(
            @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mapping, ConnectorBundle bundle, BridgePipeline pipeline) {
        return new OperationRouter(mapping, bundle.manifest(), pipeline);
    }

    @Bean
    CorrelationIdFilter correlationIdFilter() {
        return new CorrelationIdFilter();
    }
}
