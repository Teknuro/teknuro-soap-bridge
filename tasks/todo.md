# Tasks: spikes and first vertical slice

Plan: `tasks/plan.md`. Spec: `SPEC.md`. Bar: `CONSTRAINTS.md`.
Every task is TDD (failing test first) and ends with `scripts/check.sh fast`, then `./mvnw -B -ntp clean verify`.
`scripts/check.sh task` is the gate. C4 is phased (`Current phase: slice` in CONSTRAINTS.md): until Checkpoint C it reports the slice categories still missing.

---

## Phase 0: Prerequisites

### T0: Environment and baseline
**Description:** Make the gates runnable. Install the JDK, create the first commit so FloorGuard has a base, and settle the C4 phase-in question.

**Acceptance criteria:**
- [x] JDK 25 available: Temurin 25.0.5.1+2 in `~/.local/jdks/temurin-25` (SHA-256 checked against the Adoptium API). The path is in gitignored `.java-home`, which `check.sh` reads (see CLAUDE.md).
- [x] SPEC.md, CONSTRAINTS.md, CLAUDE.md, `scripts/` and `tasks/` committed on `main` (approved 2026-12-11)
- [x] C4 phase-in decided: option (a), `Current phase: slice`, and RequiredTests reads the C4 table

**Verification:**
- [ ] `scripts/check.sh fast` → `floor-guard: clean`, gitleaks no leaks

**Dependencies:** None · **Scope:** XS

---

## Phase 1: Spikes

### T1: Maven scaffold + Spike 1, CXF 4.2.5 on Spring Boot 4.2
**Description:** Create the multi-module Maven build: parent and `bridge-runtime`, Maven Wrapper, enforcer rules C2 (Java [25,26), Maven ≥ 3.9) and C11 (ban `cxf-rt-features-logging`). Add a Spring Boot 4.2 app with the CXF client modules on the classpath. Prove the context starts and a CXF `Bus` and a `Dispatch<Source>` can be created.

**Acceptance criteria:**
- [x] `CxfBootSpikeIT`: the Boot context starts with `cxf-rt-frontend-jaxws`, `cxf-rt-transports-http` and `cxf-rt-ws-security` 4.2.5; a `Dispatch<Source>` (PAYLOAD) is created; no Jakarta/Spring version conflicts (`./mvnw dependency:tree` reviewed, conflicts noted)
- [x] The enforcer fails the build when `cxf-rt-features-logging` is added (checked once by hand, then reverted)
- [x] ~~If Boot 4.2 fails~~: not needed, because Boot 4.2.0 works

**Findings (for ADR-0001 at Checkpoint A):**
- **Versions verified at runtime:** Boot 4.2.0, Spring Framework 7.1.0, CXF 4.2.5 is the `jakarta.xml.ws` provider, WSS4J 4.0.3, Jackson 3.1.8 (with jackson-annotations 2.21, as Jackson 3 expects), Tomcat 11.0.27. Maven 3.9.16 via wrapper 3.3.4 (only-script, `distributionSha256Sum` pinned).
- **Dependency tree:** one Spring version, and all Jakarta APIs are on EE 11 (xml.ws 4.0.3, xml.bind 4.0.5, xml.soap 3.0.2). No `javax.xml.*` APIs; the only `javax.*` artifact is `javax.cache:cache-api`, which WSS4J uses for its replay cache.
- **SAAJ:** `saaj-impl` 3.0.6 arrives transitively through `cxf-rt-ws-security`, so no extra dependency is needed (plan risk closed).
- **OpenSAML 5.2.3:** about 15 jars come in through WSS4J, but UsernameToken doesn't use them. Candidate for exclusion: decide at Checkpoint A or when Trivy runs (C15/C16).
- **Mockito/Byte Buddy:** the test starter warns that dynamic agent self-attach will be blocked by a future JDK. Harmless today; revisit if Mockito gets used.
- **Sandbox (agent-only):** `./mvnw` needs to write to `~/.m2` and the system temp dir, so agent runs need the sandbox off.

**Verification:**
- [ ] `./mvnw -B -ntp clean verify`
- [ ] `scripts/check.sh fast`

**Dependencies:** T0 · **Scope:** M
**Files:** `pom.xml`, `bridge-runtime/pom.xml`, `mvnw`, `.mvn/wrapper/*`, `.gitignore`, `bridge-runtime/src/main/java/com/teknuro/bridge/BridgeApplication.java`, `bridge-runtime/src/test/java/com/teknuro/bridge/spike/CxfBootSpikeIT.java`

### T2: Spike 2, Dispatch<Source> + WSS4J UsernameToken + schema validation
**Description:** Using a spike-only echo WSDL/XSD and WireMock 3.13.2, prove the client features SPEC depends on all work on `Dispatch<Source>` in PAYLOAD mode.

**Acceptance criteria:**
- [x] WireMock receives a SOAP 1.1 envelope with `wsse:UsernameToken` (PasswordText; a Timestamp if used), the configured `SOAPAction`, and a custom `X-Correlation-ID` HTTP header
- [x] With `schema-validation-enabled`, a schema-invalid outbound payload is rejected **before** sending (WireMock sees 0 requests), and a schema-invalid response is rejected
- [x] Two concurrent calls with different correlation IDs on one shared Dispatch (`thread.local.request.context=true`) each send their own header (8 threads, 300 ms overlap)
- [x] ~~If a SAAJ implementation or other extra dependency is needed~~: none needed. The only addition is WireMock 3.13.2 (`wiremock-standalone`, test scope), which SPEC §3 already lists.

**Findings (for ADR-0002 at Checkpoint A):**
- `Dispatch<Source>` PAYLOAD supports everything tested: the WSS4J interceptor is added via `((DispatchImpl<?>) d).getClient().getOutInterceptors()`; SOAPAction via `SOAPACTION_USE_PROPERTY` + `SOAPACTION_URI_PROPERTY`; headers via `MessageContext.HTTP_REQUEST_HEADERS`; `schema-validation-enabled=BOTH` validates both directions against the WSDL-imported XSD.
- **Order matters for `thread.local.request.context`:** set all shared settings (endpoint, SOAPAction, validation) first and switch on thread-local last. After the switch, a `put` reaches only the calling thread's copy.
- **Mutation-checked:** dropping schema validation fails both schema tests; dropping WSS4J fails the header test; dropping thread-local fails the concurrency test.
- **Payload leak in CXF's own logging (SPEC §6):** `org.apache.cxf.phase.PhaseInterceptorChain` logs every client fault at WARN with the full exception text. For outbound schema validation (Xerces) that text includes the **payload value** (`Value 'xxx…' with length = '21'`). Inbound validation (Woodstox) reports only lengths. → Added as a T9 acceptance criterion.
- Both validation failures surface as `jakarta.xml.ws.WebServiceException` subtypes, and the cause message can hold payload text. `SoapInvoker` must map on exception type only and never copy the message (SPEC §12 already says so).

**Verification:**
- [ ] `./mvnw -B -ntp -pl bridge-runtime verify -Dit.test=DispatchWss4jSpikeIT`

**Dependencies:** T1 · **Scope:** M
**Files:** `bridge-runtime/pom.xml` (WireMock test dep), `.../spike/DispatchWss4jSpikeIT.java`, `src/test/resources/spike/echo.wsdl`, `spike/echo.xsd`

### T3: Spike 3, java.net.http ReceiveTimeout and failure exception types
**Description:** Prove the default CXF conduit enforces ReceiveTimeout. Record which exception types arrive for each failure, because SPEC §12's `fromTransportFailure` depends on them.

**Acceptance criteria:**
- [x] ReceiveTimeout 1 s with WireMock `fixedDelay` 3 s → failure within 1.5 s (1.0 s)
- [x] ReceiveTimeout 1 s with `chunkedDribbleDelay` (headers fast, body slow, 3 s total) → failure within 1.5 s. **Corrected:** as written (10 chunks), this never trips, because ReceiveTimeout is per read. The real gap case is a stall after headers (2 chunks, 1.5 s apart), which fails in 1.0 s. The 10-chunk case is kept as a characterisation test.
- [x] Connection refused (closed local port), `CONNECTION_RESET_BY_PEER` and `EMPTY_RESPONSE`: the exception class is recorded for each (see findings; the *first cause* is what's stable, not the root cause)
- [x] Redirect (302) is not followed by default (WireMock sees no request on the target)
- [x] A timeout case failed at first, so I reran with `force.urlconnection.http.conduit=true`. Both conduits behave the same → **keep the default `java.net.http` conduit** (for ADR-0009).

**Findings (for ADR-0009 at Checkpoint A):**
- **The documented `java.net.http` timeout gap does not reproduce** on CXF 4.2.5 + JDK 25.0.5.1: a stall after headers fails in 1.0 s on the default conduit (URLConnection: 1.3 s). There's no reason to force URLConnection.
- **ReceiveTimeout is a read-inactivity timeout, not a total deadline,** on both conduits: a body trickling in chunks under 1 s apart ran 2.5 s with ReceiveTimeout 1 s and succeeded. SPEC A6 ("504 within receiveMs + 1s") holds for a silent upstream, not a trickling one. → plan.md open question 5.
- **Exception mapping:** the transport exception is the **first cause** of the `WebServiceException`, and it is the same class on both conduits:

  | Failure | First cause (java.net.http) | Root cause (java.net.http) |
  |---|---|---|
  | late headers / stalled body | `HttpTimeoutException` | `HttpTimeoutException` |
  | connection refused | `ConnectException` | `ClosedChannelException` ⚠️ |
  | connection reset | `IOException` | `SocketException` |
  | empty response | `IOException` | `EOFException` |

  The root cause differs per conduit, so `fromTransportFailure` must map on `getCause()`, checking timeout first, then `ConnectException`, then other `IOException` (`HttpTimeoutException` and `ConnectException` are both `IOException`). **SPEC §12's sample uses `rootCause(failure)`, which is wrong: fix it at Checkpoint A.**
- **Forcing URLConnection:** with the property set, `HttpClientHTTPConduit` delegates to URLConnection internally. The conduit class name stays the same, but the exceptions change.
- Connect *timeout* (as opposed to refused) was not tested: it needs a non-routable address, which isn't reliably available on localhost or in CI.

**Verification:**
- [ ] `./mvnw -B -ntp -pl bridge-runtime verify -Dit.test=ConduitTimeoutSpikeIT`

**Dependencies:** T1 · **Scope:** S
**Files:** `.../spike/ConduitTimeoutSpikeIT.java`

### T4: Spike 4, Saxon-HE 13.1 json-to-xml / xml-to-json and lockdown
**Description:** Prove the mapping approach and the lockdown from SPEC §7.1 on Saxon-HE.

**Acceptance criteria:**
- [x] A stylesheet loaded from the classpath turns a JSON string parameter into a namespaced XML element via `json-to-xml()`, and back to JSON via `xml-to-json()`, with the expected output (quotes escaped correctly)
- [x] With the lockdown config, stylesheets calling `doc()` (file and http), `unparsed-text()` (file and http), `collection()`, `xsl:evaluate` or `xsl:import` from a URL fail, and the canary HTTP server sees 0 requests. Extra cases beyond the plan: `xsl:result-document` writes no file, and `environment-variable()` / `available-environment-variables()` return nothing.
- [x] Input passed as a pre-parsed DOM (hardened `DocumentBuilder`) and wrapped via `processor.newDocumentBuilder().wrap(...)` works. Saxon does not re-parse the input.

**Findings (for ADR-0003 at Checkpoint A):**
- `json-to-xml()`, `xml-to-json()`, XSLT 3.0 maps and the JSON output all work on **Saxon-HE 13.1** (confirms what the feature matrix didn't name). No PE/EE needed.
- **Lockdown recipe**, mutation-checked one setting at a time and then in pairs:

  | Setting | What only it stops (when removed) |
  |---|---|
  | `Feature.ALLOW_EXTERNAL_FUNCTIONS=false` | `xsl:result-document` writing a file; also hides environment variables |
  | `Feature.DISABLE_XSL_EVALUATE=true` | `xsl:evaluate` |
  | `Feature.ALLOWED_PROTOCOLS=""` | `doc`, `unparsed-text`, `collection`, `xsl:import` from file/http, together with the resolver below (each alone is enough) |
  | `config.setResourceResolver(deny-all)` | as above: the second, independent layer |
  | `Feature.ENVIRONMENT_VARIABLE_RESOLVER` (empty) | `environment-variable()`, together with the first setting (each alone is enough) |

  Keep all five: two pairs of independent layers, plus `DISABLE_XSL_EVALUATE`.
- **Saxon 13.1 API:** the environment resolver is set via `Feature.ENVIRONMENT_VARIABLE_RESOLVER`; there is no `Configuration` setter.
- **One `Processor` per bundle:** nodes wrapped by one Processor can't be used by a stylesheet compiled by another ("wrong Configuration"). T7's `XsltMapper` and `SecureXml` must share a single locked-down Processor.
- **Compile from our own stream:** pass `new StreamSource(inputStream, baseUri)`. Given only a `systemId`, Saxon would fetch the stylesheet itself, through the resolver we just locked.
- **Two of my own tests were weak at first:** `doc('/etc/hosts')` and `collection('/etc/')` "passed" even with no lockdown, because the target isn't XML. Both now use well-formed XML in a temp dir and fail without the lockdown.

**Verification:**
- [ ] `./mvnw -B -ntp -pl bridge-runtime verify -Dit.test=SaxonSpikeIT` (or `-Dtest=SaxonSpikeTest` if no Spring context is needed)

**Dependencies:** T1 · **Scope:** S
**Files:** `bridge-runtime/pom.xml` (Saxon-HE), `.../spike/SaxonSpikeTest.java`, `src/test/resources/spike/*.xsl`

### Checkpoint A: Go/no-go on the stack
- [x] `./mvnw -B -ntp clean verify` green (27 tests), and all four spike tests kept
- [x] ADR-0001 (stack, incl. Boot 4.2 vs 4.1 result), ADR-0002 (Dispatch PAYLOAD, T2 evidence), ADR-0003 (Saxon mapping and lockdown, T4), ADR-0009 (conduit, T3), each with official-doc sources and spike test names
- [x] SPEC §3/§14 updated with whatever the spikes disproved; §12 `fromTransportFailure` maps on `getCause()`; A6 includes the overall deadline
- [x] **Human review: go** (2026-12-14). Open question 5 → option (a), overall deadline. OpenSAML excluded from `cxf-rt-ws-security` (`CxfBootSpikeIT.openSamlIsNotOnTheClasspath`, 23 jars removed)

---

## Phase 2: Slice building blocks

### T5: SecureXml + bridge-testkit + XML attack corpus
**Description:** One hardened factory for every XML parse, XSD validation and the Saxon `Processor` (C9). Create the `bridge-testkit` module holding the attack corpus, and prove all 9 attacks from CONSTRAINTS C10 are rejected by `SecureXml`.

**Acceptance criteria:**
- [x] `SecureXml` exposes the hardened DOM/StAX parsing, a `SchemaFactory` limited to bundle resources, and the locked-down Saxon `Processor` (lockdown from T4). No XML factory is created elsewhere in `src/main` (FloorGuard C9 clean).
- [x] The Processor applies all five T4 lockdown settings, and the T4 attack cases (doc/unparsed-text/collection/import from file and http, result-document, xsl:evaluate, environment variables) move from `SaxonSpikeTest` into `XmlSecurityTest` against `SecureXml`'s Processor. A test also asserts each of the five settings is set, because removing one of a pair fails no attack case (ADR-0003)
- [x] `XmlSecurityTest`: XXE file, XXE http, parameter-entity XXE, billion laughs, quadratic blowup, DOCTYPE, depth > 64, oversized (> 5 MiB), XInclude are each rejected in < 2 s with no file read and 0 requests to a canary server (≥ 9 cases)
- [x] CXF StAX limits from SPEC §7.1 are set as bus properties (asserted in a unit test)

**Findings:**
- `XmlSecurityTest` has 24 cases (C4 needs 9). The 9 C10 attacks are an `XmlAttack` enum in `bridge-testkit` (SPEC §8 called it `XmlAttackCorpus`). Static attacks are files in `xml-attacks/` with `${SECRET_URI}`/`${CANARY_URL}` placeholders; quadratic blowup, depth 65 and > 5 MiB are generated, so the repo holds no big fixtures.
- **XInclude isn't "rejected"; it is ignored.** `xi:include` stays a plain element. The test asserts the secret isn't in the document and the canary saw nothing.
- **Mutation-checked**, one defence removed at a time, each caught by at least one test: depth limit, the 5 MiB cap (read limit *and* check: removing only the check still rejects, because the truncated read is malformed), all DBF hardening, XInclude, the XSD bundle check, the message-free validation error, `DISABLE_XSL_EVALUATE`, `ALLOWED_PROTOCOLS`, the StAX bus property.
- **XSD resolution:** a resolver-supplied stream bypasses `ACCESS_EXTERNAL_SCHEMA=""`, which is how in-bundle includes work while everything else is blocked twice (resolver refusal, then the access property). `..` is refused outright.
- **No StAX factory of our own:** nothing in our code parses with StAX. CXF does, so `SecureXml.applyStaxLimits(bus)` sets the limits on CXF's bus. T9 must call it.
- **"Move" became "copy":** `SaxonSpikeTest` keeps its attack cases. Deleting them trips FloorGuard's `assertion-removed`, and Checkpoint A keeps all spike tests. It's the reference the lockdown was mutation-checked against.
- **C9 tightened:** the pattern only caught `.newInstance`, so `newDefaultInstance()`/`newFactory()` outside `com.teknuro.bridge.xml` slipped through. FloorGuard and CONSTRAINTS now match `.new(Default)?(Instance|Factory)`; checked with a stray-factory probe.

**Verification:**
- [ ] `./mvnw -B -ntp -pl bridge-runtime,bridge-testkit -am verify`
- [ ] `scripts/check.sh fast` (C9)

**Dependencies:** Checkpoint A · **Scope:** M
**Files:** `bridge-testkit/pom.xml`, `pom.xml` (module), `bridge-runtime/.../xml/{SecureXml,XmlRejectedException}.java`, `bridge-testkit/.../testkit/XmlAttack.java`, `bridge-testkit/src/main/resources/xml-attacks/*.xml`, `bridge-runtime/src/test/java/.../xml/XmlSecurityTest.java`, `bridge-runtime/src/test/resources/xml/*.xsd`, `scripts/FloorGuard.java` + `CONSTRAINTS.md` (C9 pattern)

### T6: Synthetic connector contract artefacts
**Description:** Create `connectors/synthetic-person` as a resources-only module with the SYNTHETIC contract from SPEC §5.1–5.4: WSDL, XSD, `openapi.yaml`, `connector.yaml` (one operation, `get-person`), README with the synthetic notice, and golden SOAP payloads for `found` and `not-found`.

**Acceptance criteria:**
- [x] Every artefact carries the `SYNTHETIC EXAMPLE – not derived from any real system` notice; `connector.yaml` has `synthetic: true`
- [x] Golden `soap-request.xml` / `soap-response.xml` validate against the XSD with xmllint (C7)
- [x] `openapi.yaml` lints clean with Redocly (C5); the 200 schema has `additionalProperties: false`; `personId` pattern is `^P[0-9]{6}$`

**Findings:**
- Golden SOAP files are **body payloads**, not envelopes: C7 validates them against `person.xsd` alone with `--nonet`, so an envelope can't validate. `not-found/soap-response.xml` is therefore the Fault **detail** (`PersonNotFound`); the mock wraps it in `soap:Fault/detail`. `request.json` / `response.json` come with the mappings in T7.
- Both validators were checked against broken copies: xmllint rejects `personId` `X12`, and Redocly fails on an invalid schema type.
- Redocly's recommended rules flagged a `localhost` server URL; it's now relative (`/`). `security: []` states there's no inbound auth in the MVP (the bridge sits behind the client's ingress); revisit if the pilot needs inbound auth.
- `connector.yaml` points at `xslt/*.xsl` files that don't exist yet (T7); nothing loads the manifest until T8.
- `soapOperation:` now appears once, so RequiredTests computes the `GoldenTest` minimum as 2 (1 operation × 2).

**Verification:**
- [ ] `xmllint --noout --nonet --schema connectors/synthetic-person/src/main/resources/connector/synthetic-person/xsd/person.xsd connectors/synthetic-person/src/test/resources/golden/*/*/soap-*.xml`
- [ ] `docker run --rm -v "$PWD:/spec" redocly/cli:2.91.0 lint /spec/connectors/synthetic-person/src/main/resources/connector/synthetic-person/openapi.yaml`

**Dependencies:** T1 · **Scope:** M (resources only)
**Files:** `connectors/synthetic-person/{pom.xml,README.md}`, `.../connector/synthetic-person/{connector.yaml,openapi.yaml,wsdl/person-service.wsdl,xsd/person.xsd}`, `src/test/resources/golden/get-person/{found,not-found}/*`

### T7: XSLT mapper + golden-file tests
**Description:** `XsltMapper` in `bridge-runtime` compiles the connector's stylesheets with the `SecureXml` Processor, builds the normalised request JSON (SPEC §5.1 mapping input), and maps request JSON → payload XML and payload XML → JSON. Add `GoldenFileRunner` to testkit (C14N XML compare, structural JSON compare, `-Dgolden.update=true` local only) and write the two XSLTs.

**Acceptance criteria:**
- [x] `SyntheticPersonGoldenTest`: request mapping for `found` equals `golden/get-person/found/soap-request.xml` (C14N), and response mapping equals `found/response.json` (≥ 2 cases, C4)
- [x] Mapped request payload validates against `person.xsd` through `SecureXml`
- [x] With `golden.update` unset, a mismatch fails and prints a diff. Nothing is ever rewritten.

**Findings:**
- `SyntheticPersonGoldenTest` has 4 cases (C4 slice minimum is 2): mapping input = `found/request.json`; request mapping = `soap-request.xml` for `found` and `not-found`, and each validates against `person.xsd`; response mapping = `found/response.json`. The fault response mapping (`fault.xsl`) is MVP scope.
- **Mutation-checked:** a stylesheet reading the wrong JSON key fails both request cases, and dropping `email` fails the response case. Each failure prints a `-`/`+` diff, and the golden files stay byte-identical.
- `XsltMapper` returns the request payload as an XML **string**. It's easy to validate (parse with `SecureXml`), compare and send (T9 can pass a `StreamSource`). It takes the response as a `Document` already parsed by `SecureXml`, wrapped by the same Processor (ADR-0003). Failures raise `MappingException` with a fixed message and no cause (→ 500 `mapping-error`).
- **C14N** uses Santuario `Canonicalizer` (inclusive C14N 1.0, no comments) at 4.0.4, the version WSS4J already brings in. Its Woodstox dependency is excluded, so CXF's Woodstox stays the only one. Santuario parses internally, so testkit creates no XML factory (C9 also covers testkit's `src/main`).
- `golden.update` mode exists (SPEC §11) but refuses to run when `CI` is set.
- **SPEC §4.2 says `bridge-testkit` depends on `bridge-runtime`.** It can't: `bridge-runtime`'s tests depend on testkit (T5), and Maven forbids the cycle. Testkit stays runtime-free; connector modules depend on both.

**Verification:**
- [ ] `./mvnw -B -ntp -pl connectors/synthetic-person -am verify`

**Dependencies:** T4, T5, T6 · **Scope:** M
**Files:** `bridge-runtime/.../mapping/XsltMapper.java`, `bridge-testkit/.../GoldenFileRunner.java`, `.../xslt/get-person.request.xsl`, `.../xslt/get-person.response.xsl`, `connectors/synthetic-person/src/test/java/.../SyntheticPersonGoldenTest.java`

### T8: Connector bundle loader + endpoint allowlist
**Description:** Load exactly one bundle from the classpath (`bridge.connector.id`) and validate it fail-fast, covering the subset the slice needs: files exist, XSLT/XSD compile, ≤ 2 operations, unique routes. Resolve `endpointRef` from `bridge.endpoints.*` and check it against `bridge.outbound.allowed-endpoints` (https only; http only on localhost under the `local`/`test` profiles).

**Acceptance criteria:**
- [x] A valid synthetic bundle loads. A missing file, broken XSLT, 3 operations, or a duplicate route each fail startup with a clear message (no payload in it).
- [x] An endpoint not on the allowlist, `http` outside `local`/`test`, or an `endpointRef` with no URL each fail startup
- [x] No code path takes a destination from request data (reviewed; the router has no access to endpoint config). Holds so far: the only route to a URL is `ConnectorBundle.endpoint()`, set once by the loader from `bridge.endpoints.*`. There is no router yet, so T10 re-checks this.

**Findings:**
- **The SPEC §5.1 manifest example was invalid YAML.** In a flow mapping, `path: /api/v1/persons/{personId}` is a syntax error (`{` opens a nested mapping). The synthetic `connector.yaml` copied it and could never have loaded. Paths are now quoted in SPEC, the synthetic manifest and the test fixture. `SyntheticPersonBundleTest` loads the real synthetic bundle, so drift like this now fails the build.
- **The manifest gained `soap.xsd`:** the loader has to know which schema to compile and validate payloads with. Added to SPEC §5.1 and the synthetic manifest.
- `connector.yaml` is parsed with SnakeYAML's `SafeConstructor` (no arbitrary types) and bound to records with Jackson `FAIL_ON_UNKNOWN_PROPERTIES`, so a typo'd key (or a smuggled `endpointUrl`) fails startup. Both libraries were already on the classpath via Boot.
- Bundle paths may not be absolute, contain `..`, `:` or `\`.
- **Allowlist:** exact match on scheme, host, port and path (case-insensitive scheme and host; default ports filled in). Credentials, query or fragment in the URL are refused. Messages name the `endpointRef` and the config key, never the URL.
- **Mutation-checked:** removing the operation limit, the route check, the path guard or the strict manifest binding each fails its own test.
- **Not wired into Spring yet.** `BridgeProperties` is a `@ConfigurationProperties` record, but nothing registers it or calls the loader at startup. The runtime has no connector on its classpath, so doing it now would break `CxfBootSpikeIT`. T10 does it (criterion added there).

**Verification:**
- [ ] `./mvnw -B -ntp -pl bridge-runtime -am verify -Dtest='ConnectorBundle*Test,EndpointAllowlist*Test'`

**Dependencies:** T5, T6 · **Scope:** M
**Files:** `bridge-runtime/.../connector/{ConnectorBundle,ConnectorBundleLoader,ConnectorManifest,BridgeProperties}.java`, `.../soap/EndpointAllowlist.java`, matching tests, `src/test/resources/connector/test-bundle/**`, synthetic `connector.yaml` + `SyntheticPersonBundleTest`, SPEC §5.1

### T9: SoapInvoker
**Description:** Promote the T2/T3 spike code into `SoapInvoker`. It is a shared `Dispatch<Source>` per operation in PAYLOAD mode, with the UsernameToken from `bridge.ws-security.*`, the per-operation SOAPAction, the `X-Correlation-ID` header, connect/receive timeouts and the conduit from ADR-0009. Outbound and inbound payloads are validated against the connector XSD via `SecureXml`.

**Acceptance criteria:**
- [x] `SyntheticPersonSoapContractIT` (WireMock, synthetic WSDL): the outbound payload is XSD-valid and carries the UsernameToken, SOAPAction and correlation header; the response payload is XSD-validated and returned as a `Source` (≥ 1 case, C4)
- [x] An XSD-invalid upstream response raises a typed `UpstreamInvalidResponse` (it will map to 502), and the exception message holds no payload text
- [x] Credentials come only from config; a test asserts the password never appears in the exception text or `toString()`
- [x] `SecureXml.applyStaxLimits` is applied to the invoker's bus, and a WireMock response nested 65 deep is rejected (→ 502), proving CXF honours the limits, not just that they are set (T5 finding)
- [x] Overall deadline (ADR-0009): a WireMock upstream trickling its body under `receiveMs` per chunk but past `connectMs + receiveMs` in total fails with a typed `UpstreamTimeout` (→ 504) within the deadline + 1 s, and cancelling releases the connection (WireMock sees exactly one request; a follow-up call succeeds)
- [x] CXF's `PhaseInterceptorChain` fault logging can't leak payloads (T2 finding): its logger is turned off in `application.yaml` (or faults are logged without the message), and a test sends a schema-invalid outbound payload with a canary value and asserts the canary is absent from all captured log output

**Findings:**
- `SyntheticPersonSoapContractIT` has 9 cases:
  - found (UsernameToken, Timestamp, SOAPAction, correlation header, sent payload re-validated);
  - 8 concurrent calls, each with its own correlation id;
  - schema-invalid response;
  - response 66 levels deep;
  - SOAP Fault;
  - late headers (receive timeout);
  - trickling body (overall deadline);
  - connection refused, with password checks;
  - invalid outbound payload, with log capture.
- **Mutation-checked**, each caught by its own case: no StAX limits on the bus, no overall deadline, no thread-local request context, no response validation, and CXF's outbound validation instead of ours. The last one puts the canary in the logs, which reproduces the T2 leak.
- **Overall deadline works as planned:** `invokeAsync` plus `Future.get(connectMs + receiveMs)` plus `cancel(true)`. The trickling call fails within 2.5 s, WireMock sees exactly one request, and the next call on the same invoker succeeds.
- **CXF reports its own response-parsing failures as `SOAPFaultException`,** the same type as a real upstream Fault. The StAX depth limit shows up this way. The invoker checks the cause chain for `XMLStreamException` first: that's `InvalidResponse(UNSAFE_OR_MALFORMED)`, and anything else is `Fault(detailElement)`.
- **Validation moved from CXF to `SecureXml`, both ways** (ADR-0002 amendment): bundle-only XSD resolution, no payload text in errors, and the leaking CXF path is never reached. An invalid outbound payload is a connector bug, so it raises `MappingException` (→ 500 `mapping-error`), not an upstream error.
- `UpstreamException` is sealed: `Timeout` (504), `Unavailable` (502), `InvalidResponse(reason)` (502), and `Fault(detailElement)` (mapped or 502). None has a cause or quotes upstream text.
- Credentials: `WsSecurityCredentials` (`@ConfigurationProperties("bridge.ws-security")`); `toString()` masks the password.
- `application.yaml` turns `org.apache.cxf.phase.PhaseInterceptorChain` off. These plain JUnit tests don't load it, and even with CXF logging on, no canary appeared in the full console output. T12's `LogCanaryIT` checks it in a Spring context.
- **Deferred:** the WireMock mapping file `wiremock/mappings/get-person-found.json` (listed under Files) is only needed by `compose.yaml` and the smoke test. The IT stubs from the golden files instead, so there's a single source of truth.
- The verification command needs `-Dfailsafe.failIfNoSpecifiedTests=false` and `-Dsurefire.failIfNoSpecifiedTests=false` with `-am`.

**Verification:**
- [ ] `./mvnw -B -ntp -pl connectors/synthetic-person -am verify -Dit.test=SyntheticPersonSoapContractIT -Dtest=NONE -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`

**Dependencies:** T2, T3, T8 · **Scope:** M
**Files:** `bridge-runtime/.../soap/{SoapInvoker.java,SoapClientConfig.java,UpstreamException.java}`, `connectors/synthetic-person/src/test/java/.../SyntheticPersonSoapContractIT.java`, `src/test/resources/wiremock/mappings/get-person-found.json`

### Checkpoint B: Building blocks green
Reviewed 2026-12-14: go (the user proceeded to T10).
- [ ] `./mvnw -B -ntp clean verify` green; `scripts/check.sh fast` clean
- [ ] C5 (Redocly) and C7 (xmllint) pass by hand
- [ ] ADR-0006 (SecureXml) written
- [ ] **Human review before wiring the HTTP layer**

---

## Phase 3: First vertical slice

### T10: E2E happy path, GET → 200 JSON
**Description:** Wire the pipeline: the operation router (from `connector.yaml` routes), a controller that builds the normalised request, `XsltMapper` → `SoapInvoker` → `XsltMapper`, and the JSON response. Add the `CorrelationIdFilter` (accept a valid inbound ID or generate a UUID; set MDC, response header and outbound header).

**Acceptance criteria:**
- [x] `SyntheticPersonE2EIT` (`@SpringBootTest(RANDOM_PORT)`, WireMock on a real port): `GET /api/v1/persons/P000123` → 200, body equals `golden/get-person/found/response.json` (SPEC §9.1-1)
- [x] WireMock verifies the received body equals the golden request after C14N, plus the UsernameToken, SOAPAction and `X-Correlation-ID` (§9.1-2, -3, -4)
- [x] `X-Correlation-ID` echoes a valid inbound value; an invalid or absent one yields a UUID (§9.1-7)
- [x] The loader runs at startup from `bridge.connector.id` + `BridgeProperties` + active profiles (T8 carry-over): a context with a broken bundle or unallowlisted endpoint fails to start (one test). The router reads routes from `ConnectorBundle.manifest()` only and never sees `endpoint()`

**Findings:**
- `SyntheticPersonE2EIT` has 4 cases:
  - the golden round trip (200, `application/json`, body = `response.json`; the received SOAP payload = `soap-request.xml` after C14N; UsernameToken; SOAPAction; correlation header);
  - a valid inbound ID is echoed and sent upstream;
  - an absent, invalid (spaces) or too-long (129) ID is replaced with a UUID that is also sent upstream;
  - only the manifest route is served (other paths 404, WireMock sees nothing).
- `BridgeStartupTest` has 3 cases: a valid bundle starts, while an unallowlisted endpoint and an unknown connector id each stop startup with the loader's message.
- **Routing:** `OperationRouter` registers one `BridgeController` per manifest operation with Spring MVC's `RequestMappingHandlerMapping`, so Spring does the path matching and there's no catch-all. The router gets `ConnectorBundle.manifest()` only.
- **Destination review (T8 carry-over), done:** the only write of the SOAP address is `SoapInvoker`'s Dispatch construction, from the loader-resolved `bundle.endpoint()`. The `http` package and `BridgePipeline` never touch it. The only request-derived value reaching CXF is the correlation ID, restricted to `[A-Za-z0-9._-]{1,128}`, so no header injection.
- **Mutation-checked:** accepting any inbound correlation ID fails the UUID case; sending a fixed ID upstream fails three cases.
- `CxfBootSpikeIT` now boots with the runtime's `test-bundle` fixture, whose WSDL became a real minimal document/literal WSDL (CXF builds a Service from it).
- **Not yet:** errors still surface as Spring's default 500. problem+json and the error-status mapping are T11/T12 and the MVP backlog.

**Verification:**
- [ ] `./mvnw -B -ntp -pl connectors/synthetic-person -am verify -Dit.test=SyntheticPersonE2EIT -Dtest=NONE -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`

**Dependencies:** T7, T8, T9 · **Scope:** M
**Files:** `bridge-runtime/.../http/{OperationRouter.java,BridgeController.java,CorrelationIdFilter.java}`, `bridge-runtime/.../BridgePipeline.java`, `connectors/synthetic-person/src/test/java/.../SyntheticPersonE2EIT.java`

### T11: Input validation → 400 problem+json, no SOAP call
**Description:** Validate path, query and body against the connector's `openapi.yaml` before mapping. Add the problem+json `@RestControllerAdvice` with the 400 and generic 500/502 entries from SPEC §5.3.

**Acceptance criteria:**
- [x] `GET /api/v1/persons/not-an-id` → 400 `application/problem+json` with `type urn:teknuro:bridge:error:invalid-request`, the field path and the rule, **not the value**, and `correlationId`. WireMock sees 0 requests (§9.1-5).
- [x] `SyntheticPersonRestContractIT`: the 200 and 400 bodies produced in tests validate against `openapi.yaml` (≥ 1 case, C4)
- [x] The OpenAPI validator library is the one you approved (plan.md open question 2), with ADR-0004 written

**Findings:**
- **networknt 3.0.9 brings two jars** (`itu`, `jackson-dataformat-yaml` 3.1.8) and no Jackson 2. Its API was read from the jar with `javap`, because the docs disagree on remote-fetch defaults.
- `RequestValidator` has 6 unit cases:
  - valid path parameter;
  - pattern violation names the field and rule, not the value;
  - query parameters typed (`20` ok, `abc` → `type`, `3` → `minimum`, missing → `required`);
  - a route missing from openapi.yaml fails loading;
  - a request body fails loading;
  - a remote `$ref` is never fetched (the canary sees 0 requests).
- `SyntheticPersonRestContractIT` has 3 cases:
  - the 200 body validates against `#/components/schemas/Person`;
  - `not-an-id` gives a 400 problem+json that validates against `Problem`, with `errors[0] = {path.personId, pattern}`, the correlation id, no value in the body, and WireMock seeing 0 requests;
  - a malformed upstream response gives a 502 `upstream-invalid-response` that matches `Problem`, with no upstream text or host.
- **Typing:** a parameter is checked as a string first and retried as a JSON number or boolean only on a `type` error. That's deterministic, and doesn't depend on the library's loose-typing mode skipping `minimum` for strings.
- **Mutation-checked:** remote fetch on, no typed retry, a problem body without `title` (caught only by the published-schema check), and no validation in the pipeline. Each fails its test.
- `ProblemAdvice` maps all SPEC §5.3 entries that exist so far. An unmapped SOAP Fault is a 502 `upstream-fault`; per-connector fault mapping is MVP scope. Spring's own 404/405 keep Boot's default body (backlog).
- **Request bodies are refused at bundle load** until the body pipeline exists (413/415/JSON depth), so no connector can run with an unvalidated body.
- The loader now also requires `openapi.yaml`; the runtime `test-bundle` got a minimal one.

**Verification:**
- [ ] `./mvnw -B -ntp -pl connectors/synthetic-person -am verify -Dit.test='SyntheticPerson*IT' -Dtest=NONE -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`

**Dependencies:** T10, validator decision · **Scope:** M
**Files:** `bridge-runtime/.../validation/RequestValidator.java`, `.../http/ProblemAdvice.java`, `.../http/BridgeError.java`, `connectors/synthetic-person/src/test/java/.../SyntheticPersonRestContractIT.java`

### T12: Structured log line, log canary, correlation ID
**Description:** Emit exactly one ECS JSON summary line per request with the SPEC §6 fields. Add `LogCanary` to testkit, which captures every appender's output, and prove the canary never appears.

**Acceptance criteria:**
- [x] One request yields exactly one INFO line containing `correlationId`, `operation`, `http.route` (template), `http.status`, `outcome` and `durationMs`, and no raw path (§9.1-6)
- [x] `SyntheticPersonLogCanaryIT`: a canary in the request (path) and in the mock response body appears in no captured output, nor do the UsernameToken password or the token XML (success path; the other 4 paths are backlog)
- [x] `bridge.logging.payloads` defaults to false, and the payload-logging dependency stays banned (C11)

**Findings:**
- **Summary line:** `RequestLogFilter` writes it through Boot's built-in ECS structured logging (`logging.structured.format.console: ecs`). Dotted keys come out nested:
  `{"message":"request completed","correlationId":…,"connector":"synthetic-person","http":{"method":"GET","status":200,"route":"/api/v1/persons/{personId}"},"outcome":"success","durationMs":166,"operation":"get-person",…}`
  - `correlationId` comes from the MDC: the log filter runs inside `CorrelationIdFilter`, and both are ordered explicitly.
  - The route is Spring's matched-pattern attribute, so the raw path is never used.
  - The outcome comes from `BridgeError` via `ProblemAdvice`, or `success`/`error` from the status.
- **`SyntheticPersonLogCanaryIT`:** a path canary (a valid personId) and a body canary (the mock's `givenName`) both go through the pipeline: the response contains the body canary. Neither appears in the captured stdout/stderr, and nor do the password, `UsernameToken`, `wsse:` or `Envelope`. Exactly one summary line, with all the fields checked.
- **No `LogCanary` class in testkit:** Boot's `OutputCaptureExtension` already captures every console appender, including CXF's JUL output, which Boot bridges to SLF4J.
- **Mutation-checked:** logging the raw path or the response JSON trips the canary assertions, and running the log filter outside the correlation filter loses `correlationId`. My first order mutation (`HIGHEST_PRECEDENCE - 1`) overflowed to the lowest precedence and changed nothing; redone as a real swap.
- **`bridge.logging.payloads`:** no flag was added. The bridge has no code that logs payloads, so a flag would be dead config. "Default false" holds by absence, which is stronger: SPEC §15 #4's proposed default is "no opt-in in the MVP". C11 (the enforcer banning `cxf-rt-features-logging`) runs in every build, and FloorGuard flags any `payloads: true`.
- **Fixed a T10 slip:** SPEC §6 limits an inbound correlation ID to 64 characters, but the filter and `openapi.yaml` allowed 128. Both are now 64, and the E2E "too long" case uses 65.
- **Not in the slice (backlog):** `traceId`/`spanId` (needs the OpenTelemetry starter), `upstreamDurationMs`, the `bridge.soap.calls` metric, and the 4 other canary paths (C12 MVP minimum 5).

**Verification:**
- [ ] `./mvnw -B -ntp -pl connectors/synthetic-person -am verify -Dit.test=SyntheticPersonLogCanaryIT -Dtest=NONE -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`

**Dependencies:** T10 · **Scope:** M
**Files:** `bridge-runtime/.../observability/RequestLogFilter.java`, `bridge-runtime/src/main/resources/application.yaml`, `bridge-testkit/.../LogCanary.java`, `connectors/synthetic-person/src/test/java/.../SyntheticPersonLogCanaryIT.java`

### Checkpoint C: First vertical slice complete
- [x] SPEC §9.1 items 1–7 each map to a passing test (latest reports, 2026-12-14):

  | §9.1 | Requirement | Passing test(s) |
  |---|---|---|
  | 1 | `GET /api/v1/persons/P000123` → 200, body = `found/response.json` | `SyntheticPersonE2EIT.getPersonReturnsTheGoldenJsonAndSendsTheGoldenSoapRequest` |
  | 2 | Outbound SOAP body = `found/soap-request.xml` after C14N, and XSD-valid before sending | same E2E test (the body WireMock received, C14N); `SyntheticPersonGoldenTest.requestMappingEqualsGoldenAndValidatesAgainstTheXsd` (found, not-found); `SyntheticPersonSoapContractIT.schemaInvalidOutboundPayloadIsRefusedBeforeSendingAndNeverReachesTheLogs` (0 requests sent) |
  | 3 | UsernameToken, `SOAPAction`, `X-Correlation-ID`, verified by WireMock | E2E test above; `SyntheticPersonSoapContractIT.foundSendsValidPayloadWithUsernameTokenSoapActionAndCorrelationIdAndReturnsValidatedResponse` |
  | 4 | SOAP response validated against `person.xsd` before mapping | `SyntheticPersonSoapContractIT.schemaInvalidResponseIsInvalidResponseWithoutPayloadText`; `SyntheticPersonRestContractIT.upstreamFailureIsA502ProblemMatchingThePublishedSchema` |
  | 5 | `not-an-id` → 400 problem+json, zero SOAP calls | `SyntheticPersonRestContractIT.invalidPersonIdIsA400ProblemThatNamesTheFieldNotTheValueAndSendsNothing` |
  | 6 | One ECS line with `correlationId`, `operation`, `http.status`, `outcome`, `durationMs`; canaries in request and mock response in no output | `SyntheticPersonLogCanaryIT.successPathLogsOneSummaryLineAndNoCanary` |
  | 7 | `X-Correlation-ID` echoes a valid inbound value, else a UUID | `SyntheticPersonE2EIT.validInboundCorrelationIdIsEchoedAndSentUpstream`, `.absentOrInvalidCorrelationIdIsReplacedWithAUuid` |
- [x] `./mvnw -B -ntp clean verify` green from a clean clone; `scripts/check.sh task` green under `Current phase: slice` (104 tests, all C4 slice categories met)
- [x] C5 Redocly: valid, 0 warnings. C7 xmllint: all 4 golden payloads validate. `gitleaks git --redact --no-banner`: 15 commits, no leaks. (C15 Trivy fs was also clean at T11.)
- [x] ADR-0004 (T11), ADR-0008 (error model), ADR-0010 (observability, logging part) written
- [x] Synthetic label in the connector README, `pom.xml`, WSDL, XSD, `openapi.yaml`, XSLTs, golden XML, test classes, and `connector.yaml` (`synthetic: true`). The golden `.json` files can't carry a comment; the connector README labels them. There's no repo-root README yet. `/actuator/info` doesn't show the flag yet because Actuator isn't added (backlog).
- [ ] **Human review, then detail the backlog into tasks**
