package com.teknuro.bridge;

import com.teknuro.bridge.mapping.XsltMapper;
import com.teknuro.bridge.soap.SoapInvoker;
import com.teknuro.bridge.validation.InvalidRequestException;
import com.teknuro.bridge.validation.RequestValidator;
import java.util.Map;
import org.w3c.dom.Document;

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

    public String handle(String operationId, Map<String, String> path, Map<String, String> query, String correlationId) {
        var violations = validator.validate(operationId, path, query);
        if (!violations.isEmpty()) throw new InvalidRequestException(violations); // before any mapping or SOAP call
        XsltMapper mapper = mappers.get(operationId);
        String payload = mapper.toSoapPayload(XsltMapper.mappingInput(operationId, path, query, null));
        Document response = invoker.invoke(operationId, payload, correlationId);
        return mapper.toJson(response);
    }
}
