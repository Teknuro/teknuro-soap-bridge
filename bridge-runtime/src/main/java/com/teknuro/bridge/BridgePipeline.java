package com.teknuro.bridge;

import com.teknuro.bridge.mapping.XsltMapper;
import com.teknuro.bridge.soap.SoapInvoker;
import com.teknuro.bridge.soap.UpstreamException;
import com.teknuro.bridge.validation.InvalidRequestException;
import com.teknuro.bridge.validation.RequestValidator;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.Map;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import org.w3c.dom.Document;
import tools.jackson.databind.JsonNode;

/** SPEC §4.1: OpenAPI validation → normalised request → request XSLT → SOAP call → response XSLT → JSON. No destination input. */
public final class BridgePipeline {

    private final Map<String, XsltMapper> mappers;
    private final RequestValidator validator;
    private final SoapInvoker invoker;
    private final ObservationRegistry observations;
    private final String connector;
    private final Supplier<Map<String, String>> traceHeaders;

    /**
     * {@code traceHeaders} returns the W3C trace context of the current span for the upstream, or an empty map when
     * propagation is off (Q10). Each SOAP call is one observation: the {@code bridge.soap.calls} timer and the
     * {@code soap.call <operation>} span (ADR-0010), tagged with low-cardinality values only.
     */
    public BridgePipeline(Map<String, XsltMapper> mappers, RequestValidator validator, SoapInvoker invoker,
            ObservationRegistry observations, String connector, Supplier<Map<String, String>> traceHeaders) {
        this.mappers = Map.copyOf(mappers);
        this.validator = validator;
        this.invoker = invoker;
        this.observations = observations;
        this.connector = connector;
        this.traceHeaders = traceHeaders;
    }

    /** Whether the operation declares a JSON request body in openapi.yaml. */
    public boolean acceptsBody(String operationId) {
        return validator.acceptsBody(operationId);
    }

    /** {@code body} is the parsed JSON body, or {@code null}; {@code upstreamMs} receives the SOAP call's duration, also when it fails. */
    public String handle(String operationId, Map<String, String> path, Map<String, String> query, JsonNode body, String correlationId,
            LongConsumer upstreamMs) {
        var violations = validator.validate(operationId, path, query, body);
        if (!violations.isEmpty()) throw new InvalidRequestException(violations); // before any mapping or SOAP call
        XsltMapper mapper = mappers.get(operationId);
        String payload = mapper.toSoapPayload(XsltMapper.mappingInput(operationId, path, query, body));
        Document response = observedCall(operationId, payload, correlationId, upstreamMs);
        return mapper.toJson(response);
    }

    private Document observedCall(String operationId, String payload, String correlationId, LongConsumer upstreamMs) {
        Observation observation = Observation.createNotStarted("bridge.soap.calls", observations)
                .contextualName("soap.call " + operationId)
                .lowCardinalityKeyValue("connector", connector)
                .lowCardinalityKeyValue("operation", operationId)
                .start();
        long start = System.nanoTime();
        String outcome = "error";
        try (Observation.Scope scope = observation.openScope()) {
            Document response = invoker.invoke(operationId, payload, correlationId, traceHeaders.get());
            outcome = "success";
            return response;
        } catch (RuntimeException e) {
            // Error status on the span and the exception class on the timer. Our exceptions carry fixed messages and no
            // cause (ADR-0008), so nothing from the payload or the fault reaches the telemetry.
            observation.error(e);
            if (e instanceof UpstreamException u) {
                outcome = switch (u) {
                    case UpstreamException.Timeout t -> "timeout";
                    case UpstreamException.Unavailable n -> "unavailable";
                    case UpstreamException.InvalidResponse r -> "invalid_response";
                    case UpstreamException.Fault f -> "fault";
                };
            }
            throw e;
        } finally {
            upstreamMs.accept((System.nanoTime() - start) / 1_000_000);
            observation.lowCardinalityKeyValue("outcome", outcome).stop();
        }
    }
}
