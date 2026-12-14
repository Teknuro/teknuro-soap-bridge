# ADR-0002: CXF `Dispatch<Source>` in PAYLOAD mode, not generated stubs

- **Status:** Accepted (chosen by the user 2026-12-11; confirmed at Checkpoint A 2026-12-14)
- **Evidence:** `DispatchWss4jSpikeIT` (T2)

## Context

The runtime must stay generic: connector-specific WSDL, XSD and XSLT live in separate connector modules (ADR-0005). `wsdl2java` stubs would put generated, connector-specific classes into the build, and would make JAXB the mapping layer next to XSLT. CXF documents the Dispatch API, but not how it combines with WSS4J, schema validation and a shared client serving concurrent requests.

## Decision

`SoapInvoker` uses one shared `Dispatch<Source>` per operation in `Service.Mode.PAYLOAD`. XSLT produces and consumes the SOAP body payload; CXF builds the envelope.

Configuration, all proven in T2:

| Need | How |
|---|---|
| UsernameToken (PasswordText + Timestamp) | `WSS4JOutInterceptor` added via `((DispatchImpl<?>) dispatch).getClient().getOutInterceptors()` |
| SOAPAction | `SOAPACTION_USE_PROPERTY=true` + `SOAPACTION_URI_PROPERTY` |
| `X-Correlation-ID` | `MessageContext.HTTP_REQUEST_HEADERS`, per call |
| XSD validation, both directions | `schema-validation-enabled=BOTH`, against the XSD the WSDL imports |
| Concurrency | `thread.local.request.context=true`, set **last** |

**Order matters:** set the shared settings (endpoint, SOAPAction, validation) first and switch on the thread-local request context last. After the switch, a `put` only reaches the calling thread's copy.

## Consequences

- Mutation-checked: removing schema validation fails both schema tests; removing WSS4J fails the header test; removing the thread-local context fails the 8-thread concurrency test.
- A schema-invalid outbound payload is rejected before anything is sent (WireMock sees 0 requests). An invalid response is rejected on receipt.
- **Payload leak in CXF's own logging.** `org.apache.cxf.phase.PhaseInterceptorChain` logs every client fault at WARN with the full exception text. For outbound validation (Xerces) that text contains the payload value. T9 must silence that logger, with a log-canary test (SPEC §6, C12).
- Validation failures arrive as `jakarta.xml.ws.WebServiceException` subtypes whose messages can hold payload text. `SoapInvoker` maps on exception type only and never copies a message (SPEC §12).
- Each connector supplies document/literal operations with a single body part. RPC/encoded, multi-part messages and MTOM are out of scope (SPEC §14).

## Amendment (T9, 2026-12-14): validation moved from CXF to `SecureXml`

`SoapInvoker` does **not** set `schema-validation-enabled`. It validates the outbound payload before sending, and the inbound payload after receiving, with `SecureXml.validate` against the bundle's XSD (`soap.xsd`). Three reasons:
- the XSD resolves only inside the bundle (ADR-0006);
- validation errors never quote payload values;
- the CXF fault path that logged the payload value (above) is never reached.

`SyntheticPersonSoapContractIT` proves it. Switching back to CXF's outbound validation puts the canary in the captured logs, and that test fails. The response is requested as a DOM (`source-preferred-format=dom`) and copied into its own Document for the response XSLT. CXF parses it with the SPEC §7.1 StAX limits set on the invoker's private bus.

## Sources

- CXF JAX-WS Dispatch API: https://cxf.apache.org/docs/jax-ws-dispatch-api.html
- CXF WS-Security (WSS4J interceptors): https://cxf.apache.org/docs/ws-security.html
- CXF FAQ: thread-safe clients (`thread.local.request.context`) and schema validation (`schema-validation-enabled`): https://cxf.apache.org/faq.html
