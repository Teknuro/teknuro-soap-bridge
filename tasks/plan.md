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
- [ ] T5: SecureXml + bridge-testkit + XML attack corpus
- [ ] T6: Synthetic connector contract artefacts
- [ ] T7: XSLT mapper + golden-file tests
- [ ] T8: Connector bundle loader + endpoint allowlist
- [ ] T9: SoapInvoker

### Checkpoint B: Building blocks green

### Phase 3: First vertical slice
- [ ] T10: E2E happy path, GET → 200 JSON
- [ ] T11: Input validation → 400, no SOAP call
- [ ] T12: Structured log line, log canary, correlation ID

### Checkpoint C: Slice complete (SPEC §9.1)

### Backlog (detailed after Checkpoint C)
Fault mapping (A5) · upstream timeout/refused/reset/empty (A6) · input limits 413/depth (A8) · redirect + allowlist hardening (A9) · TLS/mTLS with keytool-generated certs (A10) · log canary on the remaining 4 paths (A11) · actuator readiness, Prometheus, OTel span (A12) · Dockerfile + compose + smoke + Trivy (A13) · CI workflow · remaining ADRs + connector-authoring doc (A14) · second operation, if decided (A15).

## Parallelization

- **T2, T3, T4** are independent after T1. Each touches only its own spike test and fixtures.
- **T5 and T6** are independent: runtime code vs connector resources.
- **T11 and T12** both build on T10 and touch different classes. Coordinate on `BridgeController` / the error advice.
- Everything else is sequential.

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
