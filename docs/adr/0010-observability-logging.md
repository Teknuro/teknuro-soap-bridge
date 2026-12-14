# ADR-0010: Observability: ECS JSON logs, OpenTelemetry tracing, Prometheus metrics

- **Status:** Accepted. Logging at Checkpoint C (2026-12-14); tracing and metrics in T21 (2026-12-14).
- **Evidence:** `SyntheticPersonLogCanaryIT`, `SyntheticPersonE2EIT`, `SyntheticPersonSoapContractIT`, `SyntheticPersonObservabilityIT`

## Context

Operators need to find a request across the bridge and the upstream service, and to see its outcome and latency. Yet the bridge carries personal data (path parameters, SOAP bodies) and credentials (UsernameToken). Logs must therefore be useful without ever containing payloads, path values, header values other than the correlation id, fault strings or tokens (SPEC §6, A11). CXF's own logging can quote payload values (T2 finding).

## Decision

- **Format:** Spring Boot's built-in structured logging, `logging.structured.format.console: ecs` (one JSON object per line on stdout). No extra logging library.
- **One INFO summary line per request**, from `RequestLogFilter`, with message `request completed` and these fields:
  - `correlationId` (from the MDC), `connector`, `operation`;
  - `http.method`, `http.route` (the matched **template**, never the raw path), `http.status`;
  - `outcome` (`success`, or the `BridgeError` outcome, ADR-0008), `durationMs`;
  - `upstreamDurationMs` (the SOAP call alone, when one was made), and `traceId`/`spanId` from the MDC (T21).

  ECS nests the dotted keys: `"http":{"method":"GET","status":200,"route":"/api/v1/persons/{personId}"}`.
- **Correlation ID:** `CorrelationIdFilter` accepts an inbound `X-Correlation-ID` matching `^[A-Za-z0-9._-]{1,64}$`, or generates a UUID. It sets the ID on the request, the MDC and the response header, and `SoapInvoker` sends it as the outbound `X-Correlation-ID`. Filter order is explicit: the correlation filter is outermost, so every line, the summary included, carries the ID.
- **Never logged:** bodies, SOAP envelopes, fault strings, raw paths, query strings, header values other than the correlation ID, tokens and passwords. Nothing in the bridge logs payloads, and there is no opt-in flag (SPEC §15 #4 proposed default).
- **CXF:** `org.apache.cxf.phase.PhaseInterceptorChain` is `OFF` in `application.yaml`. `cxf-rt-features-logging` is banned by the enforcer (C11). Payload validation runs in `SecureXml`, so CXF's payload-quoting validation path is never reached (ADR-0002 amendment).

### Tracing and metrics (T21)

- **Libraries:** `spring-boot-starter-opentelemetry` (Micrometer Observation, OTel bridge) and `micrometer-registry-prometheus` (SPEC §3). `opentelemetry-sdk-testing` at test scope only (Q9).
- **One observation per SOAP call** in `BridgePipeline`, named `bridge.soap.calls` with contextual name `soap.call <operation>`. It is both the child span under Spring MVC's server span and the `bridge.soap.calls` timer. Tags are low-cardinality only: `connector`, `operation`, `outcome` (`success`, `timeout`, `unavailable`, `invalid_response`, `fault`, `error`).
- **Failures (T25):** a failed call is recorded on the observation (`observation.error`), so the `soap.call` span has error status and the timer an `error` tag with the exception's simple class name: a small fixed set of our own exceptions, whose messages are fixed and carry no cause (ADR-0008), so no payload or fault text reaches spans or metrics.
- **Sampling (Q13, T25):** Boot's parent-based sampler stays. A caller's sampled decision is honoured in both directions: `-01` is traced, `-00` stays unsampled (tested). The cost of caller-forced sampling is tracing capacity only.
- **`bridge.connector.info` gauge** = 1, tagged `connector`, `version`, `synthetic`.
- **No personal data in telemetry:** an `ObservationFilter` removes the server observation's `http.url` (the raw path) so spans keep only the route template; no tag or attribute holds a path value, payload or correlation id.
- **Nothing leaves the process unless configured:** OTLP span and log exporters exist only when their endpoint is set (Boot's `OtlpEndpointCondition`). The OTLP *metrics* push (`micrometer-registry-otlp`, pulled in by the starter) would default to `localhost:4318`, so `management.otlp.metrics.export.enabled` is `false`. Prometheus is pull-only, on the management port. Sampling keeps Boot's default (0.1); set `MANAGEMENT_TRACING_SAMPLING_PROBABILITY` to change it.
- **Propagation (Q10):** W3C `traceparent` (of the `soap.call` span) goes to the upstream with `X-Correlation-ID`; `bridge.tracing.propagate-upstream=false` sends only the correlation id. **Allowlist:** only `traceparent` (fixed hex format) is forwarded. An inbound `traceparent` is continued, but inbound `tracestate` and `baggage` can carry client-chosen text and are never forwarded; baggage is disabled (`management.tracing.baggage.enabled: false`). Found by an automated security review after T21; `clientBaggageAndTracestateAreNeverForwardedUpstream` failed before the fix.
- **Filter order:** correlation (`HIGHEST_PRECEDENCE`), Boot's server observation (`+1`), `RequestLogFilter` (`+2`), so the summary line is written inside the server span.

## Consequences

- `SyntheticPersonLogCanaryIT` (C12) sends a path canary and a body canary through the full pipeline. Neither appears in any captured stdout or stderr (CXF's JUL output included, via Boot's bridge), and nor do the password, `UsernameToken`, `wsse:` or `Envelope`. Exactly one summary line has every field above.
- **Mutation-checked:** logging the raw path or the response JSON fails the canary test, and running the log filter outside the correlation filter loses `correlationId` (T12).
- Developers also see JSON on the console; that's the cost of one format everywhere.
- **T21, mutation-checked:** keeping `http.url` puts the path value in the server span; not injecting the trace context drops `traceparent`; running the log filter outside the observation loses `traceId`; a fixed outcome tag misses the `invalid_response` count. `noOtlpMetricsPushUnlessConfigured` failed before the export was switched off.
- The four other canary paths are covered since T16, and the canary test still passes with tracing on.

## Sources

- Spring Boot observability, tracing and OpenTelemetry: https://docs.spring.io/spring-boot/reference/actuator/observability.html, https://docs.spring.io/spring-boot/reference/actuator/tracing.html
- Micrometer Observation API: https://docs.micrometer.io/micrometer/reference/observation.html
- W3C Trace Context (`traceparent`, flags): https://www.w3.org/TR/trace-context/

- Spring Boot logging, structured logging (`logging.structured.format.console`): https://docs.spring.io/spring-boot/reference/features/logging.html
- Elastic Common Schema: https://www.elastic.co/docs/reference/ecs
- SLF4J fluent API (`atInfo().addKeyValue(...)`): https://www.slf4j.org/manual.html
