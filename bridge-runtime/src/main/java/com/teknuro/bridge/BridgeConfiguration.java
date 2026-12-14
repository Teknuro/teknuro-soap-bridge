package com.teknuro.bridge;

import com.teknuro.bridge.connector.BridgeProperties;
import com.teknuro.bridge.connector.ConnectorBundle;
import com.teknuro.bridge.connector.ConnectorBundleLoader;
import com.teknuro.bridge.http.CorrelationIdFilter;
import com.teknuro.bridge.http.HttpLimits;
import com.teknuro.bridge.http.OperationRouter;
import com.teknuro.bridge.observability.ConnectorInfoContributor;
import com.teknuro.bridge.observability.RequestLogFilter;
import com.teknuro.bridge.soap.SoapInvoker;
import com.teknuro.bridge.soap.TlsProperties;
import com.teknuro.bridge.soap.WsSecurityCredentials;
import java.util.Set;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** Loads the one connector bundle at startup (fail-fast, SPEC §5.1) and wires the pipeline and its routes. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({BridgeProperties.class, WsSecurityCredentials.class, HttpLimits.class, TlsProperties.class})
public class BridgeConfiguration {

    @Bean
    ConnectorBundle connectorBundle(BridgeProperties props, Environment env) {
        String id = props.connector() == null ? null : props.connector().id();
        return ConnectorBundleLoader.load(ConnectorBundleLoader.classpathRoot(id), props, Set.of(env.getActiveProfiles()));
    }

    @Bean(destroyMethod = "close")
    SoapInvoker soapInvoker(ConnectorBundle bundle, WsSecurityCredentials credentials, TlsProperties tls) {
        return new SoapInvoker(bundle, credentials, tls);
    }

    @Bean
    BridgePipeline bridgePipeline(ConnectorBundle bundle, SoapInvoker invoker) {
        return new BridgePipeline(bundle.mappers(), bundle.validator(), invoker);
    }

    /** Routes come from the manifest only; the router never sees the endpoint (SPEC §7.3). */
    @Bean
    OperationRouter operationRouter(
            @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mapping, ConnectorBundle bundle, BridgePipeline pipeline,
            HttpLimits limits) {
        return new OperationRouter(mapping, bundle.manifest(), pipeline, limits);
    }

    @Bean
    ConnectorInfoContributor connectorInfoContributor(ConnectorBundle bundle) {
        return new ConnectorInfoContributor(bundle.manifest());
    }

    /** Outermost: every log line of the request, including the summary, carries the correlation id. */
    @Bean
    FilterRegistrationBean<CorrelationIdFilter> correlationIdFilter() {
        var registration = new FilterRegistrationBean<>(new CorrelationIdFilter());
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    @Bean
    FilterRegistrationBean<RequestLogFilter> requestLogFilter(ConnectorBundle bundle) {
        var registration = new FilterRegistrationBean<>(new RequestLogFilter(bundle.manifest().id()));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 1);
        return registration;
    }
}
