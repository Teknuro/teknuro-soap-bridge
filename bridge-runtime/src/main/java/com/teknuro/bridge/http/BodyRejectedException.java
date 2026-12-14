package com.teknuro.bridge.http;

/** The request body was refused before parsing: too large (413) or not JSON (415). Fixed message, no cause. */
public final class BodyRejectedException extends RuntimeException {

    private final BridgeError error;

    BodyRejectedException(BridgeError error) {
        super("request body rejected: " + error, null, false, false);
        this.error = error;
    }

    public BridgeError error() {
        return error;
    }
}
