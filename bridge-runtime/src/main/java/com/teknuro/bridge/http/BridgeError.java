package com.teknuro.bridge.http;

/** The error model of SPEC §5.3: RFC 9457 type suffix, status and a fixed title, plus the SPEC §6 log outcome. */
public enum BridgeError {
    INVALID_REQUEST(400, "invalid-request", "Request does not match the API contract", "invalid_request"),
    NOT_FOUND(404, "not-found", "No such resource", "invalid_request"),
    METHOD_NOT_ALLOWED(405, "method-not-allowed", "Method not allowed for this resource", "invalid_request"),
    PAYLOAD_TOO_LARGE(413, "payload-too-large", "Request body is too large", "invalid_request"),
    UNSUPPORTED_MEDIA_TYPE(415, "unsupported-media-type", "Request body must be application/json", "invalid_request"),
    UPSTREAM_FAULT(502, "upstream-fault", "Upstream SOAP service returned a fault", "fault"),
    UPSTREAM_INVALID_RESPONSE(502, "upstream-invalid-response", "Upstream SOAP service returned an invalid response", "invalid_response"),
    UPSTREAM_UNAVAILABLE(502, "upstream-unavailable", "Upstream SOAP service is unavailable", "unavailable"),
    UPSTREAM_TIMEOUT(504, "upstream-timeout", "Upstream SOAP service timed out", "timeout"),
    MAPPING_ERROR(500, "mapping-error", "Connector mapping failed", "error"),
    INTERNAL_ERROR(500, "internal-error", "Internal error", "error");

    private final int status;
    private final String type;
    private final String title;
    private final String outcome;

    BridgeError(int status, String suffix, String title, String outcome) {
        this.status = status;
        this.type = "urn:teknuro:bridge:error:" + suffix;
        this.title = title;
        this.outcome = outcome;
    }

    public int status() {
        return status;
    }

    public String type() {
        return type;
    }

    public String title() {
        return title;
    }

    /** The SPEC §6 log {@code outcome}. */
    public String outcome() {
        return outcome;
    }
}
