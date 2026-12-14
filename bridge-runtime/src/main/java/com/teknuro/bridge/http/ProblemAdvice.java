package com.teknuro.bridge.http;

import com.teknuro.bridge.connector.ConnectorBundle;
import com.teknuro.bridge.connector.ConnectorManifest.Fault;
import com.teknuro.bridge.mapping.MappingException;
import com.teknuro.bridge.observability.RequestLogFilter;
import com.teknuro.bridge.soap.FaultMatcher;
import com.teknuro.bridge.soap.UpstreamException;
import com.teknuro.bridge.validation.InvalidRequestException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Maps every exception once to RFC 9457 problem+json (SPEC §5.3, §12). Bodies hold the type, a fixed title,
 * the status and the correlation id, plus field paths and rules for a 400: never payloads, fault strings,
 * hosts or exception messages. Spring's own 404/405 are mapped too, so the main port never serves Boot's error body.
 */
@RestControllerAdvice
public class ProblemAdvice {

    private final Map<String, List<Fault>> faultsByOperation;

    public ProblemAdvice(ConnectorBundle bundle) {
        Map<String, List<Fault>> faults = new HashMap<>();
        bundle.manifest().operations().forEach(op -> faults.put(op.id(), op.faults() == null ? List.of() : op.faults()));
        this.faultsByOperation = Map.copyOf(faults);
    }

    @ExceptionHandler(InvalidRequestException.class)
    ResponseEntity<Map<String, Object>> invalidRequest(InvalidRequestException e, HttpServletRequest request) {
        List<Map<String, String>> errors = e.violations().stream().map(v -> Map.of("path", v.path(), "rule", v.rule())).toList();
        return problem(BridgeError.INVALID_REQUEST, request, errors);
    }

    /** No route matched. The raw path is never echoed. */
    @ExceptionHandler({NoHandlerFoundException.class, NoResourceFoundException.class})
    ResponseEntity<Map<String, Object>> notFound(Exception e, HttpServletRequest request) {
        return problem(BridgeError.NOT_FOUND, request, null);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<Map<String, Object>> methodNotAllowed(HttpRequestMethodNotSupportedException e, HttpServletRequest request) {
        return problem(BridgeError.METHOD_NOT_ALLOWED, request, null, e.getHeaders()); // Allow: the supported methods
    }

    /** A fault listed in the operation's {@code faults:} gets its configured status and type; nothing from the fault body. */
    @ExceptionHandler(UpstreamException.Fault.class)
    ResponseEntity<Map<String, Object>> fault(UpstreamException.Fault e, HttpServletRequest request) {
        Object operation = request.getAttribute(RequestLogFilter.OPERATION);
        return FaultMatcher.match(faultsByOperation.get(String.valueOf(operation)), e.detailElement())
                .map(f -> problem(f.status(), "urn:teknuro:bridge:error:" + f.type(), BridgeError.UPSTREAM_FAULT, request))
                .orElseGet(() -> problem(BridgeError.UPSTREAM_FAULT, request, null));
    }

    @ExceptionHandler(BodyRejectedException.class)
    ResponseEntity<Map<String, Object>> bodyRejected(BodyRejectedException e, HttpServletRequest request) {
        return problem(e.error(), request, null);
    }

    @ExceptionHandler(UpstreamException.class)
    ResponseEntity<Map<String, Object>> upstream(UpstreamException e, HttpServletRequest request) {
        BridgeError error = switch (e) {
            case UpstreamException.Timeout t -> BridgeError.UPSTREAM_TIMEOUT;
            case UpstreamException.Unavailable u -> BridgeError.UPSTREAM_UNAVAILABLE;
            case UpstreamException.InvalidResponse r -> BridgeError.UPSTREAM_INVALID_RESPONSE;
            case UpstreamException.Fault f -> BridgeError.UPSTREAM_FAULT; // not reached: fault(...) handles it
        };
        return problem(error, request, null);
    }

    @ExceptionHandler(MappingException.class)
    ResponseEntity<Map<String, Object>> mapping(MappingException e, HttpServletRequest request) {
        return problem(BridgeError.MAPPING_ERROR, request, null);
    }

    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<Map<String, Object>> internal(RuntimeException e, HttpServletRequest request) {
        return problem(BridgeError.INTERNAL_ERROR, request, null);
    }

    private static ResponseEntity<Map<String, Object>> problem(BridgeError error, HttpServletRequest request, Object errors) {
        return problem(error, request, errors, HttpHeaders.EMPTY);
    }

    /** A connector-configured status and type, with the title and outcome of {@code like}. */
    private static ResponseEntity<Map<String, Object>> problem(int status, String type, BridgeError like, HttpServletRequest request) {
        return problem(status, type, like, request, null, HttpHeaders.EMPTY);
    }

    private static ResponseEntity<Map<String, Object>> problem(BridgeError error, HttpServletRequest request, Object errors, HttpHeaders headers) {
        return problem(error.status(), error.type(), error, request, errors, headers);
    }

    private static ResponseEntity<Map<String, Object>> problem(
            int status, String type, BridgeError like, HttpServletRequest request, Object errors, HttpHeaders headers) {
        request.setAttribute(RequestLogFilter.OUTCOME, like.outcome());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", type);
        body.put("title", like.title());
        body.put("status", status);
        body.put("correlationId", request.getAttribute(CorrelationIdFilter.ATTRIBUTE));
        if (errors != null) body.put("errors", errors);
        return ResponseEntity.status(status).headers(headers).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
    }
}
