package com.teknuro.bridge.connector;

import com.teknuro.bridge.mapping.XsltMapper;
import com.teknuro.bridge.validation.RequestValidator;
import java.net.URI;
import java.net.URL;
import java.util.Map;
import javax.xml.validation.Schema;
import net.sf.saxon.s9api.Processor;

/**
 * A loaded, validated connector bundle. {@code endpoint} is resolved from deployment config and checked
 * against the allowlist; only the SOAP invoker reads it, the HTTP side never does (SPEC §7.3).
 */
public record ConnectorBundle(
        ConnectorManifest manifest, URL root, Processor processor, Schema schema, Map<String, XsltMapper> mappers, RequestValidator validator,
        URI endpoint) {}
