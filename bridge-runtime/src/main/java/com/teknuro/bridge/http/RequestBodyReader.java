package com.teknuro.bridge.http;

import com.teknuro.bridge.validation.InvalidRequestException;
import com.teknuro.bridge.validation.RequestValidator.Violation;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.exc.StreamConstraintsException;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * SPEC §7.2: reads a JSON request body within the limits. Only {@code application/json} (415); at most
 * {@code maxBytes}, refused from {@code Content-Length} or after reading one byte more, so a chunked stream
 * is never read in full (413); nesting depth 32 and strings of 64 KiB (400). Errors never quote the body.
 */
final class RequestBodyReader {

    static final int MAX_DEPTH = 32;
    static final int MAX_STRING_LENGTH = 64 * 1024;

    private static final JsonMapper JSON = JsonMapper.builder(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(MAX_DEPTH).maxStringLength(MAX_STRING_LENGTH).build())
            .build()).build();

    private RequestBodyReader() {}

    /** The parsed body, or {@code null} when the request has none. */
    static JsonNode read(HttpServletRequest request, int maxBytes) {
        String contentType = request.getContentType();
        if (contentType != null && !isJson(contentType)) throw new BodyRejectedException(BridgeError.UNSUPPORTED_MEDIA_TYPE);
        if (request.getContentLengthLong() > maxBytes) throw new BodyRejectedException(BridgeError.PAYLOAD_TOO_LARGE);
        byte[] bytes;
        try {
            bytes = request.getInputStream().readNBytes(maxBytes + 1);
        } catch (IOException e) {
            throw new UncheckedIOException("request body could not be read", null);
        }
        if (bytes.length > maxBytes) throw new BodyRejectedException(BridgeError.PAYLOAD_TOO_LARGE);
        if (bytes.length == 0) return null;
        if (contentType == null) throw new BodyRejectedException(BridgeError.UNSUPPORTED_MEDIA_TYPE);
        try {
            return JSON.readTree(bytes);
        } catch (StreamConstraintsException e) {
            throw new InvalidRequestException(List.of(new Violation("body", "limits")));
        } catch (JacksonException e) {
            throw new InvalidRequestException(List.of(new Violation("body", "syntax")));
        }
    }

    private static boolean isJson(String contentType) {
        try {
            MediaType type = MediaType.parseMediaType(contentType);
            return MediaType.APPLICATION_JSON.equalsTypeAndSubtype(type);
        } catch (InvalidMediaTypeException e) {
            return false;
        }
    }
}
