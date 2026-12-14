package com.teknuro.bridge;

import com.teknuro.bridge.mapping.XsltMapper;
import com.teknuro.bridge.soap.SoapInvoker;
import com.teknuro.bridge.validation.InvalidRequestException;
import com.teknuro.bridge.validation.RequestValidator;
import java.util.Map;
import org.w3c.dom.Document;
import tools.jackson.databind.JsonNode;

/** SPEC §4.1: OpenAPI validation → normalised request → request XSLT → SOAP call → response XSLT → JSON. No destination input. */
public final class BridgePipeline {

    private final Map<String, XsltMapper> mappers;
    private final RequestValidator validator;
    private final SoapInvoker invoker;

    public BridgePipeline(Map<String, XsltMapper> mappers, RequestValidator validator, SoapInvoker invoker) {
        this.mappers = Map.copyOf(mappers);
        this.validator = validator;
        this.invoker = invoker;
    }

    /** Whether the operation declares a JSON request body in openapi.yaml. */
    public boolean acceptsBody(String operationId) {
        return validator.acceptsBody(operationId);
    }

    /** {@code body} is the parsed JSON body, or {@code null}. */
    public String handle(String operationId, Map<String, String> path, Map<String, String> query, JsonNode body, String correlationId) {
        var violations = validator.validate(operationId, path, query, body);
        if (!violations.isEmpty()) throw new InvalidRequestException(violations); // before any mapping or SOAP call
        XsltMapper mapper = mappers.get(operationId);
        String payload = mapper.toSoapPayload(XsltMapper.mappingInput(operationId, path, query, body));
        Document response = invoker.invoke(operationId, payload, correlationId);
        return mapper.toJson(response);
    }
}
