package com.teknuro.bridge.mapping;

/**
 * A connector stylesheet failed to compile or run (a connector bug, SPEC §5.3 → 500 mapping-error).
 * Fixed message, no cause: Saxon messages can quote the data being mapped (SPEC §12).
 */
public class MappingException extends RuntimeException {

    MappingException(String message) {
        super(message, null, false, false);
    }
}
