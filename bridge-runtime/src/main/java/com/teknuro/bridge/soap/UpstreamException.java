package com.teknuro.bridge.soap;

import javax.xml.namespace.QName;

/**
 * The upstream SOAP call failed (SPEC §5.3). Fixed messages and no cause: CXF, parser and transport
 * messages can quote payloads, fault strings or hostnames (SPEC §12). Map on the type.
 */
public abstract sealed class UpstreamException extends RuntimeException {

    private UpstreamException(String message) {
        super(message, null, false, false);
    }

    /** Connect or receive timeout, or the overall deadline (ADR-0009) → 504 upstream-timeout. */
    public static final class Timeout extends UpstreamException {
        Timeout() {
            super("upstream SOAP call timed out");
        }
    }

    /** Connection refused or reset, empty response, TLS failure → 502 upstream-unavailable. */
    public static final class Unavailable extends UpstreamException {
        Unavailable() {
            super("upstream SOAP service unavailable");
        }
    }

    /** The response is not safe, well-formed or schema-valid XML → 502 upstream-invalid-response. */
    public static final class InvalidResponse extends UpstreamException {

        public enum Reason { UNSAFE_OR_MALFORMED, SCHEMA }

        private final Reason reason;

        InvalidResponse(Reason reason) {
            super("upstream SOAP response rejected: " + reason);
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }

    /** A SOAP Fault. Only the detail element's name is kept, for fault mapping; never the faultstring. */
    public static final class Fault extends UpstreamException {

        private final QName detailElement;

        Fault(QName detailElement) {
            super("upstream SOAP fault" + (detailElement == null ? "" : ": " + detailElement));
            this.detailElement = detailElement;
        }

        /** {@code null} when the fault has no detail element. */
        public QName detailElement() {
            return detailElement;
        }
    }
}
