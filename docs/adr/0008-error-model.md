# ADR-0008: Error model: RFC 9457 problem+json with a fixed status mapping

- **Status:** Accepted (Checkpoint C, 2026-12-14)
- **Evidence:** `SyntheticPersonRestContractIT`, `RequestValidatorTest`, `SyntheticPersonSoapContractIT`

## Context

API callers need errors they can act on. Error responses must never leak what the bridge handles: payloads, SOAP fault strings, upstream hostnames or URLs, stack traces, credentials, or the submitted values that failed validation (SPEC §5.3, §7.6). The upstream fails in distinct ways (timeout, refused connection, invalid response, SOAP Fault), and callers and dashboards need to tell them apart.

## Decision

Every error is `application/problem+json` (RFC 9457), produced in one place, `ProblemAdvice`, from one enum, `BridgeError`:

| Situation | Exception | Status | `type` (`urn:teknuro:bridge:error:` + …) | Log `outcome` |
|---|---|---|---|---|
| Path, query or body breaks `openapi.yaml`, or the body is not parseable JSON within depth 32 / strings 64 KiB | `InvalidRequestException` | 400 | `invalid-request` | `invalid_request` |
| Body over `bridge.http.max-body-bytes` (256 KiB) | `BodyRejectedException` | 413 | `payload-too-large` | `invalid_request` |
| Body not `application/json` | `BodyRejectedException` | 415 | `unsupported-media-type` | `invalid_request` |
| No route matches | `NoHandlerFoundException` | 404 | `not-found` | `invalid_request` |
| Route exists, method does not | `HttpRequestMethodNotSupportedException` | 405 (+ `Allow`) | `method-not-allowed` | `invalid_request` |
| SOAP Fault whose detail element is in the operation's `faults:` | `UpstreamException.Fault` | as configured (4xx/5xx) | as configured | `fault` |
| Any other SOAP Fault, or one with no detail | `UpstreamException.Fault` | 502 | `upstream-fault` | `fault` |
| Response not safe, well-formed or XSD-valid | `UpstreamException.InvalidResponse` | 502 | `upstream-invalid-response` | `invalid_response` |
| Refused, reset, empty response, TLS failure | `UpstreamException.Unavailable` | 502 | `upstream-unavailable` | `unavailable` |
| Connect, receive or overall-deadline timeout | `UpstreamException.Timeout` | 504 | `upstream-timeout` | `timeout` |
| Our mapping failed or produced XSD-invalid XML | `MappingException` | 500 | `mapping-error` | `error` |
| Any other runtime exception | — | 500 | `internal-error` | `error` |

The body is exactly `type`, `title` (fixed per type), `status` and `correlationId`. A 400 adds `errors[]` of `{path: "<in>.<name>", rule: <JSON Schema keyword>}`; for a body the path is `body` plus the schema-defined property path, and an unparseable body is `body`/`syntax`, one over Jackson's `StreamReadConstraints` `body`/`limits`.

Exceptions are built so they can't leak:
- `UpstreamException`, `MappingException` and `XmlRejectedException` have fixed messages and **no cause** (`super(msg, null, false, false)`). CXF, Saxon and parser messages can quote the document, so nothing upstream is kept.
- `ProblemAdvice` never reads an exception message.
- CXF reports its own response-parsing failures as `SOAPFaultException`, the same type as a real Fault. `SoapInvoker` checks the cause chain for `XMLStreamException` first, so those become `invalid-response`, not `upstream-fault` (T9).

## Consequences

- Every body produced in `SyntheticPersonRestContractIT` validates against the published `Problem` schema (C6). Removing `title` fails that check (mutation-checked in T11). The 400 body never contains the submitted value, and the 502 body never contains upstream text or `localhost`.
- Static resource mappings are off (`spring.web.resources.add-mappings: false`), so an unknown path reaches `NoHandlerFoundException` instead of matching `/**`; the 404/405 log line therefore has no `http.route` (T13).
- Fault mapping (T14): `FaultMatcher` compares the detail element's exact QName with `faults[].match`; the loader refuses a `match` that isn't `{namespace}LocalName`, a status outside 4xx/5xx, or a `type` outside `[a-z0-9]+(-[a-z0-9]+)*`. A mapped problem keeps the fixed `upstream-fault` title, and nothing from the fault body is exposed (no fault XSLT in the MVP, Q8).
- A new error situation means a new `BridgeError` constant with its status, type, title and outcome, plus a contract-test case.

## Sources

- RFC 9457, Problem Details for HTTP APIs: https://www.rfc-editor.org/rfc/rfc9457
- SPEC §5.3 (error table), §7.6 (secrets), §12 (exceptions mapped once)
