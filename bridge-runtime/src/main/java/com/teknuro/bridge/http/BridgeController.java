package com.teknuro.bridge.http;

import com.teknuro.bridge.BridgePipeline;
import com.teknuro.bridge.observability.RequestLogFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

/** Handles one connector operation; registered on its manifest route by {@link OperationRouter}. */
public final class BridgeController {

    private final String operationId;
    private final BridgePipeline pipeline;

    BridgeController(String operationId, BridgePipeline pipeline) {
        this.operationId = operationId;
        this.pipeline = pipeline;
    }

    public ResponseEntity<String> handle(
            @PathVariable Map<String, String> path, @RequestParam Map<String, String> query, HttpServletRequest request) {
        request.setAttribute(RequestLogFilter.OPERATION, operationId);
        String correlationId = (String) request.getAttribute(CorrelationIdFilter.ATTRIBUTE);
        String json = pipeline.handle(operationId, path, query, correlationId);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(json);
    }
}
