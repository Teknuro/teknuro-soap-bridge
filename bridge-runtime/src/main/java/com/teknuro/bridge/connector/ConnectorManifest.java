package com.teknuro.bridge.connector;

import java.util.List;

/** {@code connector.yaml} (SPEC §5.1). Unknown fields are refused, so a typo can't silently drop a setting. */
public record ConnectorManifest(
        String id, String version, boolean synthetic, Soap soap, List<Operation> operations, Security security) {

    public record Soap(String wsdl, String xsd, String service, String port, String soapVersion, String endpointRef) {}

    public record Operation(
            String id, Http http, String soapOperation, String soapAction, Mapping request, Mapping response,
            List<Fault> faults, Timeouts timeouts) {}

    public record Http(String method, String path) {}

    public record Mapping(String xslt, String element) {}

    public record Fault(String match, int status, String type) {}

    public record Timeouts(int connectMs, int receiveMs) {}

    public record Security(String wsSecurity, String passwordType) {}
}
