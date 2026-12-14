package com.teknuro.bridge.validation;

import java.util.List;

/** The request breaks the connector's OpenAPI contract (SPEC §5.3 → 400 invalid-request). Values are never kept. */
public class InvalidRequestException extends RuntimeException {

    private final List<RequestValidator.Violation> violations;

    public InvalidRequestException(List<RequestValidator.Violation> violations) {
        super("request does not match the OpenAPI contract", null, false, false);
        this.violations = List.copyOf(violations);
    }

    public List<RequestValidator.Violation> violations() {
        return violations;
    }
}
