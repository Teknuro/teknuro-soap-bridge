package com.teknuro.bridge.http;

import com.teknuro.bridge.BridgePipeline;
import com.teknuro.bridge.observability.RequestLogFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import tools.jackson.databind.JsonNode;

/** Handles one connector operation; registered on its manifest route by {@link OperationRouter}. */
public final class BridgeController {

    private final String operationId;
    private final BridgePipeline pipeline;
    private final int maxBodyBytes;

    BridgeController(String operationId, BridgePipeline pipeline, int maxBodyBytes) {
        this.operationId = operationId;
        this.pipeline = pipeline;
        this.maxBodyBytes = maxBodyBytes;
    }

    public ResponseEntity<String> handle(
            @PathVariable Map<String, String> path, @RequestParam Map<String, String> query, HttpServletRequest request) {
        request.setAttribute(RequestLogFilter.OPERATION, operationId);
        String correlationId = (String) request.getAttribute(CorrelationIdFilter.ATTRIBUTE);
        JsonNode body = pipeline.acceptsBody(operationId) ? RequestBodyReader.read(request, maxBodyBytes) : null;
        String json = pipeline.handle(operationId, path, query, body, correlationId,
                ms -> request.setAttribute(RequestLogFilter.UPSTREAM_DURATION, ms));
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(json);
    }
}
