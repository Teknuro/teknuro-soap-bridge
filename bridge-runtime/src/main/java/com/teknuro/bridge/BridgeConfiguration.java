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
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.binder.MeterBinder;
import io.micrometer.observation.ObservationFilter;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.server.observation.ServerRequestObservationContext;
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
    BridgePipeline bridgePipeline(ConnectorBundle bundle, SoapInvoker invoker, ObjectProvider<ObservationRegistry> observations,
            ObjectProvider<Tracer> tracer, ObjectProvider<Propagator> propagator,
            @Value("${bridge.tracing.propagate-upstream:true}") boolean propagateUpstream) {
        Supplier<Map<String, String>> traceHeaders = Map::of;
        Tracer t = tracer.getIfAvailable();
        Propagator p = propagator.getIfAvailable();
        if (propagateUpstream && t != null && p != null) {
            // Allowlist: only traceparent (fixed hex format) crosses to the upstream. tracestate and baggage can carry
            // client-chosen text from the inbound request and are never forwarded.
            traceHeaders = () -> {
                Map<String, String> headers = new HashMap<>();
                var context = t.currentTraceContext().context();
                if (context != null) p.inject(context, headers, Map::put);
                String traceparent = headers.get("traceparent");
                return traceparent == null ? Map.of() : Map.of("traceparent", traceparent);
            };
        }
        return new BridgePipeline(bundle.mappers(), bundle.validator(), invoker,
                observations.getIfAvailable(() -> ObservationRegistry.NOOP), bundle.manifest().id(), traceHeaders);
    }

    /** {@code bridge.connector.info} = 1, tagged with the connector's identity (ADR-0010). */
    @Bean
    MeterBinder connectorInfoGauge(ConnectorBundle bundle) {
        var m = bundle.manifest();
        return registry -> Gauge.builder("bridge.connector.info", () -> 1)
                .description("The loaded connector bundle")
                .tags("connector", m.id(), "version", m.version(), "synthetic", String.valueOf(m.synthetic()))
                .register(registry);
    }

    /** Server spans keep the route template but not the raw URL: path values can be personal data (SPEC §6). */
    @Bean
    ObservationFilter dropRawUrl() {
        return context -> {
            if (context instanceof ServerRequestObservationContext) context.removeHighCardinalityKeyValue("http.url");
            return context;
        };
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
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 2); // inside Boot's observation filter (+1): the line carries trace ids
        return registration;
    }
}
