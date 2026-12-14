package com.teknuro.bridge.mapping;

/**
 * A connector stylesheet failed to compile or run, or produced a payload the XSD rejects (a connector bug,
 * SPEC §5.3 → 500 mapping-error).
 * Fixed message, no cause: Saxon messages can quote the data being mapped (SPEC §12).
 */
public class MappingException extends RuntimeException {

    public MappingException(String message) {
        super(message, null, false, false);
    }
}
