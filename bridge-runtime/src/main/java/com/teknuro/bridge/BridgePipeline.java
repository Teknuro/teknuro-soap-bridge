package com.teknuro.bridge;

import com.teknuro.bridge.mapping.XsltMapper;
import com.teknuro.bridge.soap.SoapInvoker;
import java.util.Map;
import org.w3c.dom.Document;

/** SPEC §4.1: normalised request → request XSLT → SOAP call → response XSLT → JSON. No destination input. */
public final class BridgePipeline {

    private final Map<String, XsltMapper> mappers;
    private final SoapInvoker invoker;

    public BridgePipeline(Map<String, XsltMapper> mappers, SoapInvoker invoker) {
        this.mappers = Map.copyOf(mappers);
        this.invoker = invoker;
    }

    public String handle(String operationId, Map<String, String> path, Map<String, String> query, String correlationId) {
        XsltMapper mapper = mappers.get(operationId);
        String payload = mapper.toSoapPayload(XsltMapper.mappingInput(operationId, path, query, null));
        Document response = invoker.invoke(operationId, payload, correlationId);
        return mapper.toJson(response);
    }
}
