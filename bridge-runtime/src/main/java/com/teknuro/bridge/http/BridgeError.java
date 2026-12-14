package com.teknuro.bridge.http;

/** The error model of SPEC §5.3: RFC 9457 type suffix, status and a fixed title. */
public enum BridgeError {
    INVALID_REQUEST(400, "invalid-request", "Request does not match the API contract"),
    UPSTREAM_FAULT(502, "upstream-fault", "Upstream SOAP service returned a fault"),
    UPSTREAM_INVALID_RESPONSE(502, "upstream-invalid-response", "Upstream SOAP service returned an invalid response"),
    UPSTREAM_UNAVAILABLE(502, "upstream-unavailable", "Upstream SOAP service is unavailable"),
    UPSTREAM_TIMEOUT(504, "upstream-timeout", "Upstream SOAP service timed out"),
    MAPPING_ERROR(500, "mapping-error", "Connector mapping failed"),
    INTERNAL_ERROR(500, "internal-error", "Internal error");

    private final int status;
    private final String type;
    private final String title;

    BridgeError(int status, String suffix, String title) {
        this.status = status;
        this.type = "urn:teknuro:bridge:error:" + suffix;
        this.title = title;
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
}
