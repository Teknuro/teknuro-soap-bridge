package com.teknuro.bridge.xml;

/**
 * XML refused by {@link SecureXml}: unsafe, malformed, too big, or not schema-valid. The message is a
 * fixed category and there is no cause, because parser messages can quote the document (SPEC §12).
 */
public class XmlRejectedException extends RuntimeException {

    XmlRejectedException(String message) {
        super(message, null, false, false);
    }
}
