# ADR-0010: Observability: ECS JSON logs, one summary line per request (logging part)

- **Status:** Accepted for logging (Checkpoint C, 2026-12-14). The metrics and tracing parts are still proposed (backlog).
- **Evidence:** `SyntheticPersonLogCanaryIT`, `SyntheticPersonE2EIT`, `SyntheticPersonSoapContractIT`

## Context

Operators need to find a request across the bridge and the upstream service, and to see its outcome and latency. Yet the bridge carries personal data (path parameters, SOAP bodies) and credentials (UsernameToken). Logs must therefore be useful without ever containing payloads, path values, header values other than the correlation id, fault strings or tokens (SPEC §6, A11). CXF's own logging can quote payload values (T2 finding).

## Decision

- **Format:** Spring Boot's built-in structured logging, `logging.structured.format.console: ecs` (one JSON object per line on stdout). No extra logging library.
- **One INFO summary line per request**, from `RequestLogFilter`, with message `request completed` and these fields:
  - `correlationId` (from the MDC), `connector`, `operation`;
  - `http.method`, `http.route` (the matched **template**, never the raw path), `http.status`;
  - `outcome` (`success`, or the `BridgeError` outcome, ADR-0008), `durationMs`.

  ECS nests the dotted keys: `"http":{"method":"GET","status":200,"route":"/api/v1/persons/{personId}"}`.
- **Correlation ID:** `CorrelationIdFilter` accepts an inbound `X-Correlation-ID` matching `^[A-Za-z0-9._-]{1,64}$`, or generates a UUID. It sets the ID on the request, the MDC and the response header, and `SoapInvoker` sends it as the outbound `X-Correlation-ID`. Filter order is explicit: the correlation filter is outermost, so every line, the summary included, carries the ID.
- **Never logged:** bodies, SOAP envelopes, fault strings, raw paths, query strings, header values other than the correlation ID, tokens and passwords. Nothing in the bridge logs payloads, and there is no opt-in flag (SPEC §15 #4 proposed default).
- **CXF:** `org.apache.cxf.phase.PhaseInterceptorChain` is `OFF` in `application.yaml`. `cxf-rt-features-logging` is banned by the enforcer (C11). Payload validation runs in `SecureXml`, so CXF's payload-quoting validation path is never reached (ADR-0002 amendment).

## Consequences

- `SyntheticPersonLogCanaryIT` (C12) sends a path canary and a body canary through the full pipeline. Neither appears in any captured stdout or stderr (CXF's JUL output included, via Boot's bridge), and nor do the password, `UsernameToken`, `wsse:` or `Envelope`. Exactly one summary line has every field above.
- **Mutation-checked:** logging the raw path or the response JSON fails the canary test, and running the log filter outside the correlation filter loses `correlationId` (T12).
- Developers also see JSON on the console; that's the cost of one format everywhere.
- **Backlog (MVP):**
  - `traceId`/`spanId` and spans (needs `spring-boot-starter-opentelemetry`);
  - `upstreamDurationMs`;
  - `bridge.soap.calls` and `bridge.connector.info` metrics;
  - the four other canary paths (fault, timeout, invalid request, invalid response) that C12 requires at MVP.

## Sources

- Spring Boot logging, structured logging (`logging.structured.format.console`): https://docs.spring.io/spring-boot/reference/features/logging.html
- Elastic Common Schema: https://www.elastic.co/docs/reference/ecs
- SLF4J fluent API (`atInfo().addKeyValue(...)`): https://www.slf4j.org/manual.html
