# Implementation Plan: Teknuro SOAP Bridge, spikes and first vertical slice

Status: **Approved 2026-12-11**. Written 2026-12-11 from SPEC.md and CONSTRAINTS.md.
Task details live in `tasks/todo.md`.

## Overview

The four spikes (§10/§14 of SPEC) come first. They test the claims about the stack that official docs don't confirm, while switching course is still cheap. Each spike is kept as a `*SpikeIT` regression test, so a later version bump that breaks the assumption fails the build. After a go/no-go checkpoint we build the first vertical slice (SPEC §9.1): one `GET /api/v1/persons/{id}` through validation, XSLT, CXF, the WireMock mock, XSD validation and back to JSON, with one payload-free log line.

The rest of the MVP (faults, upstream failures, limits, TLS/mTLS, observability, container, CI) is listed as a backlog. It gets detailed after the slice checkpoint, because the spikes may change it.

## Architecture decisions carried in

From SPEC §4.3 and your answers on 2026-12-11:

- Java 25 LTS, Spring Boot 4.2.x, CXF 4.2.5, Saxon-HE 13.1, Maven. Spike 1 confirms or falls back to Boot 4.1.x.
- CXF `Dispatch<Source>` in PAYLOAD mode. Spike 2 confirms WSS4J and schema validation work on Dispatch.
- XSLT 3.0 `json-to-xml()` / `xml-to-json()` on Saxon-HE, locked down. Spike 4.
- HTTP conduit: `java.net.http` by default, URLConnection if spike 3 shows ReceiveTimeout gaps.
- Connector is a resources-only Maven module. Every XML parse goes through `SecureXml` (CONSTRAINTS C9).
- **Spikes use their own tiny test fixtures** (an echo WSDL/XSD in `bridge-runtime/src/test/resources/spike/`), not the synthetic connector. That keeps them about framework behaviour and lets them run in parallel with connector work.

## Dependency graph

```
T0 prerequisites (JDK 25, first commit, C4 phase-in decision)
 └─ T1 Maven scaffold + Spike 1 (CXF 4.2.5 on Boot 4.2)
     ├─ T2 Spike 2: Dispatch<Source> + WSS4J UsernameToken + schema validation
     ├─ T3 Spike 3: java.net.http ReceiveTimeout            (T2–T4 parallel)
     └─ T4 Spike 4: Saxon-HE json-to-xml + lockdown
         ══ Checkpoint A: go/no-go, ADR-0001/0002/0003/0009
     ├─ T5 SecureXml + bridge-testkit + XML attack corpus   (needs T4 learnings)
     ├─ T6 Synthetic connector contract (WSDL, XSD, OpenAPI, manifest)   (parallel to T5)
     │    ├─ T7 XSLT mapper + golden tests                  (T4, T5, T6)
     │    └─ T8 Connector bundle loader + endpoint allowlist (T5, T6)
     │         └─ T9 SoapInvoker (Dispatch, WSS4J, XSD in/out)   (T2, T3, T8)
     ══ Checkpoint B: all slice building blocks green in isolation
     └─ T10 E2E happy path: GET → 200 JSON                  (T7, T8, T9)
         ├─ T11 Input validation → 400 problem+json, no SOAP call   (needs OpenAPI validator decision)
         └─ T12 Structured log line + log canary, correlation ID    (T11 and T12 parallel)
     ══ Checkpoint C: first vertical slice (SPEC §9.1 items 1–7)
```

## Task list (index)

### Phase 0: Prerequisites
- [x] T0: JDK 25 installed, first commit on `main`, C4 phase-in decided

### Phase 1: Spikes (fail fast)
- [x] T1: Maven scaffold + Spike 1, CXF 4.2.5 on Boot 4.2
- [x] T2: Spike 2, Dispatch<Source> + WSS4J UsernameToken + schema validation
- [x] T3: Spike 3, java.net.http ReceiveTimeout and failure exception types
- [x] T4: Spike 4, Saxon-HE json-to-xml/xml-to-json and lockdown

### Checkpoint A: Go/no-go on the stack

### Phase 2: Slice building blocks
- [x] T5: SecureXml + bridge-testkit + XML attack corpus
- [x] T6: Synthetic connector contract artefacts
- [x] T7: XSLT mapper + golden-file tests
- [x] T8: Connector bundle loader + endpoint allowlist
- [x] T9: SoapInvoker

### Checkpoint B: Building blocks green

### Phase 3: First vertical slice
- [x] T10: E2E happy path, GET → 200 JSON
- [x] T11: Input validation → 400, no SOAP call
- [x] T12: Structured log line, log canary, correlation ID

### Checkpoint C: Slice complete (SPEC §9.1): approved 2026-12-14

## MVP plan (after Checkpoint C)

Goal: SPEC §9.2 A1–A15, then CONSTRAINTS `Current phase: mvp` with `scripts/check.sh full` green.

### Dependency graph

```
Slice (T0–T12) ── done
 │
 ├─ Phase 4: error paths (all build on ProblemAdvice / BridgeError / SoapInvoker)
 │    T13 problem+json 404/405 ──┐
 │    T14 SOAP Fault mapping (A5) ┼─ T16 log canary: 4 remaining paths (A11)
 │    T15 upstream failures end-to-end (A6, A9 redirect) ┘
 │  ══ Checkpoint D: every error path is problem+json, mapped, and canary-clean
 │
 ├─ Phase 5: inputs and transport
 │    T17 request bodies: 413 / 415 / JSON depth / unknown props (A8)
 │     └─ T18 second synthetic operation, zero runtime diff (A15)   [needs Q7: yes]
 │    T19 TLS + mTLS with test-time keytool certs (A10)            (independent of T17/T18)
 │  ══ Checkpoint E: inputs and transport hardened
 │
 └─ Phase 6: operations
      T20 Actuator: management port 8081, liveness/readiness/info (A12 part)
       ├─ T21 OpenTelemetry span + Prometheus metrics + traceId/spanId/upstreamDurationMs in the log line (A12)
       └─ T22 Dockerfile + compose.yaml + smoke + Trivy image (A13, C16, C17)
      T23 MVP close-out: ADR-0005/0006/0007, docs/connector-authoring.md, A1–A15 map, phase → mvp (A14)  [not in the requested list]
    ══ Checkpoint F: MVP complete (check.sh full green under `Current phase: mvp`)
```

### Task list (index)

#### Phase 4: Error paths
- [x] T13: problem+json for 404 and 405 (Spring's own errors)
- [x] T14: SOAP Fault mapping, `faults:` → configured status (A5)
- [x] T15: Upstream failures end-to-end: timeout, refused, reset, empty, redirect (A6, A9) *(added: C4 `UpstreamFailureIT` MVP minimum 4)*
- [x] T16: Log canary on the fault, timeout, invalid-request and invalid-response paths (A11)
- [x] T16b: contract tests for the 500 problem bodies (added at Checkpoint D)

#### Checkpoint D: Error paths complete (approved 2026-12-14)

#### Phase 5: Inputs and transport
- [x] T17: Request bodies: size 413, `Content-Type` 415, JSON depth/strings, unknown properties (A8)
- [x] T18: Second synthetic operation with a body, zero `bridge-runtime` diff (A15)
- [x] T19: TLS and mTLS to the upstream (A10)

#### Checkpoint E: Inputs and transport hardened (approved 2026-12-14)

#### Phase 6: Operations
- [x] T20: Actuator on port 8081: liveness, readiness, info (A12)
- [x] T21: OpenTelemetry span and Prometheus metrics; trace ids in the log line (A12)
- [x] T22: Dockerfile, compose.yaml, smoke test, Trivy image (A13, C16, C17)
- [x] T23: MVP close-out: remaining ADRs, connector-authoring doc, A1–A15 map, `Current phase: mvp` (A14) *(added: A14)*
- [x] T24: SOAP requests over ~4 KB fail with 502 (chunked bodies); found in the MVP review

#### Checkpoint F: MVP complete (approved 2026-12-14)

Not planned unless you ask: a CI workflow (SPEC §15 #10, CI platform undecided); A7's "each attack also as an upstream response" (`XmlSecurityIT`). C4 is already met by `XmlSecurityTest`, and T9 covers depth through CXF. Tell me if you want either as a task.

## Post-MVP hardening (after Checkpoint F)

Source: the MVP review of `a69d325..HEAD`, suggestions #3–#13 (verified against the code or by live probes; none is a known exploitable flaw). T25 and T26 both edit `BridgePipeline.java`, so T26 follows T25; the rest touch separate files: (T25 → T26) ∥ T27 ∥ T28 ∥ T29 → Checkpoint G.

#### Phase 7: Hardening
- [ ] T25: span error status for failed SOAP calls; sampling decision (#3, #12; Q13)
- [ ] T26: fault mapping resolved in the pipeline, duplicate `faults:` refused, optional title (#5, #6, #13; Q14)
- [ ] T27: request-body robustness: client aborts, limit range, duplicate JSON keys (#4, #7, #11; Q15, Q17, Q18)
- [ ] T28: Tomcat-level rejections answer with problem+json and one log line (#8)
- [ ] T29: compose bound to localhost, mock off the host; images pinned by digest (#9, #10; Q16)

#### Checkpoint G: Post-MVP hardening
- [ ] `check.sh full` green, every item #3–#13 mapped to a test or decision, human review

## Parallelization

- **T2, T3, T4** are independent after T1. Each touches only its own spike test and fixtures.
- **T5 and T6** are independent: runtime code vs connector resources.
- **T11 and T12** both build on T10 and touch different classes. Coordinate on `BridgeController` / the error advice.
- Everything else is sequential.
- **MVP:**
  - T13, T14 and T15 touch different handlers but all edit `ProblemAdvice`/`BridgeError`, so do them in sequence (small).
  - T19 (TLS) and T20 (Actuator) are independent of Phase 4 and of each other.
  - T21 and T22 both need T20.

## Risks and mitigations

| Risk | Impact | Mitigation |
|---|---|---|
| CXF 4.2.5 doesn't run on Boot 4.2 (Spring 7.1, Jackson 3) | High | T1 first. Fallback: Boot 4.1.x, which CXF 4.2.5 builds against. Record in ADR-0001. |
| ~~WSS4J or schema validation doesn't work with `Dispatch<Source>` PAYLOAD~~ Closed by T2 | — | T2. Fallback: MESSAGE mode with our own envelope. Last resort is wsdl2java stubs, which reopens ADR-0002 with you. |
| ~~WS-Security needs an extra SAAJ implementation dependency~~ Closed by T1: `saaj-impl` 3.0.6 is transitive | — | T2 finds out. A new dependency is an "ask first" item, so T2 stops and asks. |
| ~~`java.net.http` conduit ignores ReceiveTimeout mid-body~~ Closed by T3: a stall after headers times out on both conduits | — | T3 tests a delayed body, not only a delayed header. Fallback is `force.urlconnection.http.conduit=true`. |
| CXF `PhaseInterceptorChain` logs fault text containing payload values (T2) | High | T9 acceptance: logger off plus a canary test |
| ~~Saxon lockdown can't block `doc()` / `unparsed-text()`~~ Closed by T4: five settings, two independent layers | — | T4. Fallback: reject the stylesheet at load time if it uses those functions (static check), plus a resolver. |
| **C4 minimums fail every `check.sh task` until the MVP is complete** | High (gate gets ignored) | Decide in T0. See Open Questions. |
| OpenAPI validator library unknown for OpenAPI 3.1 + Jackson 3 | Med | Decide before T11 (SPEC §15 #5). T10 can run before it. |
| A12 says "readiness DOWN with an invalid bundle", but the runtime fails fast and never starts | Med | Q6. Recommended: keep fail-fast, reword A12 to "never becomes ready, process exits non-zero". |
| Compose: the allowlist only permits http to localhost, 127.0.0.1 and host.docker.internal | Med | T22 publishes the mock on the host and points the bridge at `http://host.docker.internal:<port>` (`extra_hosts: host-gateway` on Linux). No SPEC change. |
| Fat-jar packaging vs "connector as its own image layer" (ADR-0005) | Med | T22: Boot executable jar with `PropertiesLauncher` and `loader.path=/app/connectors/`, connector jar in its own `COPY` layer. Verified by the smoke test. |
| A span assertion needs a test-only OpenTelemetry SDK artifact | Low | Q9: an "ask first" dependency, test scope only. |
| Request-body support needs an operation with a body; the synthetic connector only has GET | Med | T17 tests against a POST in the runtime `test-bundle` fixture. T18 then adds a synthetic POST without touching the runtime (A15). |
| ~~`Dispatch` request context shared across concurrent requests~~ Closed by T2 (switch thread-local on last) | — | T2 includes a two-thread test with `thread.local.request.context=true`. |

## Open questions (need your input)

1. **Resolved 2026-12-11: option (a)**, `Current phase: slice`. ~~C4 phase-in (blocks T1's verification).~~ CONSTRAINTS C4 requires every test category (faults, upstream failures, 5 log-canary paths, …) at its MVP minimum. So `scripts/check.sh task` fails on every task until the backlog is done, and a gate that is always red gets ignored. Options:
   - **(a) Recommended:** add a `Required from` column to the C4 table (`slice` / `mvp`) and a `Current phase:` line in CONSTRAINTS.md. RequiredTests enforces only categories due in the current phase. Moving the phase forward only tightens, and FloorGuard flags moving it back.
   - (b) Keep C4 as-is and run only C3 (`RequiredTests --c3-only`) until the MVP checkpoint.
2. **Resolved 2026-12-14: networknt `json-schema-validator` 3.0.9, OpenAPI 3.1 dialect (ADR-0004).** ~~OpenAPI request validator (SPEC §15 #5): needed by T11.~~
3. **UsernameToken PasswordText + Timestamp, and SOAP 1.1:** the spikes and slice use these defaults unless you say otherwise (SPEC §15 #2, #3).
4. **Resolved 2026-12-11: initial commit on `main`.** ~~First commit.~~ OK to commit SPEC.md, CONSTRAINTS.md, CLAUDE.md and `scripts/` as the initial commit on a new `main` branch (the repo is on `master` with no commits)? FloorGuard needs a base.
5. **Resolved 2026-12-14: option (a)**, recorded in ADR-0009 and the T9 acceptance criteria. ~~Total request deadline (new, from T3).~~ CXF's ReceiveTimeout only limits *inactivity*, so an upstream trickling bytes under `receiveMs` apart can keep a request open indefinitely. Options:
   - **(a) Recommended:** `SoapInvoker` enforces one overall deadline per call (`connectMs + receiveMs`, or a new `deadlineMs`) by running `dispatch.invokeAsync` and waiting with a timeout, then cancelling. Over the limit → 504 `upstream-timeout`. One test in T9.
   - (b) Accept inactivity-only for the MVP and reword SPEC A6 to say so.
6. **Readiness with an invalid bundle (A12, T20).**
   - **(a) Recommended:** keep fail-fast. An invalid bundle stops startup, readiness never reports UP and the process exits non-zero. This is visible as a crash loop. Reword A12.
   - (b) Start degraded: readiness DOWN, every route 503. More code, and a broken deployment looks "running".
7. **Second synthetic operation (SPEC §15 #11, A15, T18).**
   - **(a) Recommended:** yes, a SYNTHETIC `POST /api/v1/persons/search` → `FindPersons`. It's the vehicle for request bodies, and proves a new operation needs no runtime change.
   - (b) No. Then A15 stays unproven, and bodies are only tested on the runtime fixture.
8. **Fault detail mapping (`get-person.fault.xsl`, SPEC §5.1 optional, T14).**
   - **(a) Recommended:** not in the MVP. A mapped fault returns the fixed problem body with the connector's `type` and `status`, and nothing from the fault is exposed.
   - (b) Build the optional fault XSLT, so reviewed detail fields can appear in the problem.
9. **Test dependency for the span assertion (T21):** `io.opentelemetry:opentelemetry-sdk-testing` (test scope, in-memory exporter), or assert via Micrometer's `TestObservationRegistry` (`micrometer-observation-test`, test scope)? Recommended: the OTel SDK testing artifact, because it asserts the exported span itself.
10. **`traceparent` to the upstream (SPEC §15 #7, T21).** Recommended: propagate W3C `traceparent` alongside `X-Correlation-ID`, on by default, with `bridge.tracing.propagate-upstream=false` to turn it off.
11. **Base image (SPEC §15 #9, T22).** Recommended: `eclipse-temurin:25-jre` (the SPEC proposal; Trivy-scanned in C16). Alternative: distroless Java 25 (smaller and no shell, but also no shell for debugging; the smoke test only uses `docker inspect` and HTTP, so it works with either).
12. **Problem types for Spring's own errors (T13):** add `not-found` (404) and `method-not-allowed` (405) to SPEC §5.3 and ADR-0008. Recommended: yes.
13. **Resolved 2026-12-14: option (a).** ~~Caller-forced sampling~~ ** (review #12, T25).** A caller's `traceparent …-01` currently forces the bridge to sample. It costs tracing-backend capacity only, and no data leaves.
    - **(a) Recommended:** keep honouring it (Boot's default parent-based sampler) and document it. The callers are the client's integration platform behind its ingress, and following its sampled traces end to end is the point of propagation (Q10).
    - (b) A sampler that ignores the remote flag, so the bridge's own ratio decides.
14. **Resolved 2026-12-14: option (a).** ~~Mapped-fault title~~ ** (review #13, T26).**
    - **(a) Recommended:** an optional `title` per `faults:` entry, loader-validated, defaulting to today's generic title.
    - (b) Keep the generic title and document it in the connector guide.
15. **Resolved 2026-12-14: option (a).** ~~Client disconnects while sending the body~~ ** (review #4, T27).**
    - **(a) Recommended:** treat it as 400 `invalid-request` with rule `incomplete` and outcome `invalid_request`. The client never sees the response; the point is a log line and metric that don't count it as a server error.
    - (b) A new outcome `client_aborted`, added to SPEC §6, with no problem body.
16. **Resolved 2026-12-14: option (a).** ~~Pinning images by digest~~ ** (review #10, T29).** SPEC §13 lists "a base image change" as "ask first". Pinning the *approved* tags to their current digests keeps the same images.
    - **(a) Recommended:** pin now. Bumps are a manual, reviewed one-line change until a CI platform or Renovate exists (SPEC §15 #10), and each bump reruns C16.
    - (b) Wait until CI exists and let Renovate pin and bump.
17. **Resolved 2026-12-14: option (a).** ~~Rule name for duplicate JSON keys~~ ** (review #11, T27).**
    - **(a) Recommended:** `syntax`, the same as other unparseable bodies.
    - (b) A dedicated `duplicateKey`.
18. **Resolved 2026-12-14: option (a).** ~~Range for `bridge.http.max-body-bytes`~~ ** (review #7, T27).**
    - **(a) Recommended:** 1 KiB to 16 MiB, with the 256 KiB default unchanged. Anything outside fails startup. Raising the default stays "ask first".
    - (b) Only reject values ≤ 0 and overflow.

