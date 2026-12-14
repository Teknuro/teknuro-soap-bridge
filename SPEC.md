# Spec: Teknuro SOAP Bridge (MVP)

Status: **Draft, awaiting review**. Last updated: 2026-12-11.

> **Input note.** The brief said to read `docs/technical-plan.md` and `examples/pilot/`. Both were missing when this was written: `docs/` and `examples/pilot/` are empty. No real WSDL, pilot configuration or client system has been supplied. Everything connector-specific below uses a **synthetic `GetPerson` example**. It proves the runtime's mechanics and says **nothing** about compatibility with any real client system.

---

## 1. Objective

### What we are building

A **stateless runtime** that does the following:

1. Exposes REST/JSON endpoints described by an OpenAPI contract.
2. Validates each request.
3. Converts it into one synchronous SOAP/XML call to a single, preconfigured SOAP service.
4. Converts the SOAP response, or the SOAP Fault, back into JSON.

The runtime is **generic**. Everything specific to one SOAP service lives in a separately packaged **connector**: WSDL, XSD, OpenAPI, configuration, XSLT mappings and tests.

### Why

Integration consumers such as Celigo flows, NetSuite scripts and modern services speak REST/JSON. Many client back-office systems still only expose SOAP. Today every integration hand-builds envelopes, WS-Security headers and fault handling. The bridge puts that work in one place that is tested and observable, behind a stable REST contract.

### Target users

| User | Needs |
|---|---|
| **API consumer** (integration flow, script, service) | A stable REST/JSON endpoint, clear errors, a correlation ID to quote in support requests. |
| **Connector author** (Teknuro integration engineer) | A defined bundle format: drop in WSDL/XSD, write two XSLT mappings and golden files, with no Java changes. |
| **Operator** (whoever runs the container) | Health and readiness probes, metrics, traces, structured logs without payloads, secrets supplied at deploy time. |

### Success

The first vertical slice in §9.1 runs green in CI against the local mock SOAP service. The full MVP acceptance criteria in §9.2 hold. A connector author can add the second operation by changing only connector files.

---

## 2. Scope

### In scope (MVP)

- One SOAP service per deployment, with **at most two** SOAP operations.
- REST → SOAP only. Synchronous request/response only.
- Java 25 LTS and Spring Boot 4.2. Apache CXF for SOAP and WS-Security. Saxon-HE (XSLT 3.0) for mappings.
- WS-Security: **UsernameToken only** (decided 2026-12-11).
- TLS and mTLS for the outbound SOAP call.
- An OpenAPI 3.1 contract per connector (contract-first).
- A local mock SOAP service for development and tests.
- A Docker image made of the runtime plus one connector.
- Health, readiness, metrics, tracing and correlation IDs.
- ADRs for significant decisions.

### Non-goals (MVP)

- No GUI.
- No database, queue, message store or persistence of any kind.
- No automatic retries. A failure returns to the caller once.
- No SOAP → REST direction, subscriptions, callbacks or delivery indications.
- No orchestration: one REST request maps to exactly one SOAP call.
- No AI in the request path.
- No WS-Security variants beyond UsernameToken: no X.509 signing, encryption, SAML or WS-SecurityPolicy negotiation.
- **No claim** that an arbitrary WSDL can be turned into a correct REST API automatically. Each connector's REST contract and mappings are written and reviewed by a person.
- No multi-connector routing inside one process.
- No caching of SOAP responses.

---

## 3. Verified technology choices

Checked against official sources on 2026-12-11. Everything the docs left unconfirmed was proven by the spikes (T1–T4) and recorded at Checkpoint A on 2026-12-14 (ADR-0001, 0002, 0003, 0009).

| Component | Version | Notes and source |
|---|---|---|
| Java | **25 LTS** (Temurin) | Newest LTS. JDK 27 is GA but not LTS. adoptium.net/support |
| Spring Boot | **4.2.x** (4.2.0 GA 2026-11-19) | Java 17–27, Spring Framework 7.1, Jackson 3, Tomcat 11. docs.spring.io/spring-boot/system-requirements.html |
| Apache CXF | **4.2.5** (2026-12-10, includes CVE fixes) | The 4.2 line targets Spring 7 and Jakarta EE 11, with a Java 17 baseline. cxf.apache.org/download.html. The 4.2.5 parent POM builds against Boot 4.1.3, but **confirmed on Boot 4.2.0 / Spring 7.1.0** by `CxfBootSpikeIT` (ADR-0001). |
| CXF modules | `cxf-rt-frontend-jaxws`, `cxf-rt-transports-http`, `cxf-rt-ws-security` | Client only. We host no SOAP endpoint, so we don't use the `cxf-spring-boot-starter-jaxws` starter, which would pull in the CXF servlet. |
| WSS4J | 4.0.3 (managed by CXF 4.2.5) | cxf-parent-4.2.5.pom. **OpenSAML is excluded** (`org.opensaml:*`): UsernameToken needs no SAML (ADR-0001). |
| Saxon | **Saxon-HE 13.1** (MPL 2.0) | XSLT 3.0 basic, XPath 3.1 maps/arrays/JSON and higher-order functions are all in HE. Streaming and schema-awareness are EE only and **not needed**. saxonica.com/html/products/feature-matrix-13.html. `json-to-xml`/`xml-to-json` aren't named there but are **confirmed on HE** by `SaxonSpikeTest`, along with the lockdown (ADR-0003). |
| Observability | Actuator, `micrometer-registry-prometheus`, `spring-boot-starter-opentelemetry` (new in Boot 4.0) | Built-in structured logging (`ecs`). docs.spring.io/spring-boot/reference/actuator/* |
| OpenAPI validation | `com.networknt:json-schema-validator` **3.0.9** (Apache 2.0) | OpenAPI 3.1 dialect, Jackson 3. Remote `$ref`s blocked. Chosen by the user 2026-12-14 (ADR-0004). github.com/networknt/json-schema-validator |
| Mock SOAP | WireMock **3.13.2** (stable; 4.x is beta) | Plain HTTP stubs with XML matching. wiremock.org |
| Build | Maven 3.9+ (Maven Wrapper committed) | CXF 4.2 requires Maven 3.9+. |

Compatibility rule: **CXF 4.2.x requires Boot 4.x.** Never mix CXF 4.1 (Spring 6) with Boot 4, or CXF 4.2 with Boot 3.

---

## 4. Architecture

### 4.1 Request flow

```
HTTP request
  │  CorrelationIdFilter: accept or generate the ID, put it in MDC and on the span
  │  Size limit (413), media-type check (415)
  ▼
OperationRouter        connector.yaml route (method + path template) → operation id
  ▼
RequestValidator       OpenAPI 3.1 schema: path, query, body (400 problem+json)
  ▼
RequestMapper (XSLT)   normalised request JSON → SOAP body payload XML (Saxon-HE)
  ▼
XsdValidator           payload validated against the connector XSD before sending (500 on mapping bug)
  ▼
SoapInvoker (CXF)      Dispatch<Source>, PAYLOAD mode
                       WSS4J UsernameToken, TLS/mTLS, connect/receive timeouts
                       endpoint = fixed from config, checked against the allowlist
  ▼                    ┌───────────── SOAP Fault → FaultMapper → 4xx/5xx problem+json
XsdValidator           response payload validated (502 on violation)
  ▼
ResponseMapper (XSLT)  SOAP body payload XML → JSON
  ▼
HTTP 200 JSON          + X-Correlation-ID header; one structured log line, no payload
```

### 4.2 Module boundaries (Maven multi-module)

| Module | Responsibility | Depends on |
|---|---|---|
| `bridge-runtime` | The Spring Boot application. Loads and validates exactly one connector bundle at startup. Contains the pipeline above, security hardening, the error model and observability. **No connector-specific content.** | — |
| `bridge-testkit` | Shared test support: golden-file runner, malicious XML payload corpus, throwaway TLS certificates (`TestCertificates`). Test scope only. | — (no runtime dependency, so the runtime's own tests can use it; T7 finding) |
| `connectors/synthetic-person` | **SYNTHETIC** example connector: WSDL, XSD, `connector.yaml`, `openapi.yaml`, XSLT, WireMock mappings, golden files, connector and E2E tests. | `bridge-runtime` (provided), `bridge-testkit` (test) |

Dependencies point one way: connectors → runtime. The runtime never imports connector code. A connector contains **no Java production code**, only resources and tests.

### 4.3 Key design decisions (each becomes an ADR)

| # | Decision | Status |
|---|---|---|
| ADR-0001 | Java 25 LTS, Spring Boot 4.2.x, CXF 4.2.5, Saxon-HE 13.1, Maven | Decided (user, 2026-12-11) |
| ADR-0002 | CXF `Dispatch<Source>` in **PAYLOAD** mode instead of `wsdl2java` stubs, so the runtime stays generic and XSLT owns the mapping | Decided (user) |
| ADR-0003 | XSLT 3.0 mappings using `json-to-xml()` / `xml-to-json()` on Saxon-HE, with a five-setting lockdown. Stylesheets come only from the connector bundle on the classpath. | Accepted (Checkpoint A) |
| ADR-0004 | Contract-first OpenAPI per connector. Requests are validated against it at runtime (networknt json-schema-validator 3.x, OpenAPI 3.1 dialect) and responses in tests. | Accepted (T11) |
| ADR-0005 | Each connector is its own Maven module, added to the image as a separate layer | Accepted (T22) |
| ADR-0006 | One hardened XML parser factory used for every XML parse | Accepted (T5, C9) |
| ADR-0007 | WS-Security limited to UsernameToken via WSS4J | Accepted (T9) |
| ADR-0008 | Error model: RFC 9457 `application/problem+json` and the status mapping in §5.3 | Accepted (Checkpoint C) |
| ADR-0009 | HTTP conduit: keep the `java.net.http` default, map failures on the first cause, one overall deadline per call | Accepted (Checkpoint A) |
| ADR-0010 | Observability: ECS JSON logs, OpenTelemetry tracing, Prometheus metrics | Accepted (logging at Checkpoint C, tracing and metrics in T21) |

ADRs go in `docs/adr/NNNN-title.md` (Context, Decision, Consequences, Sources).

---

## 5. Contracts

### 5.1 Connector bundle contract

A connector module puts its resources under `src/main/resources/connector/<connector-id>/`:

```
connector/synthetic-person/
├── connector.yaml          # the manifest below
├── openapi.yaml            # REST contract (OpenAPI 3.1)
├── wsdl/person-service.wsdl
├── xsd/person.xsd
└── xslt/
    ├── get-person.request.xsl
    ├── get-person.response.xsl
    └── get-person.fault.xsl        # optional: fault detail → safe error fields
```

`connector.yaml` (illustrative, final schema settled during the slice):

```yaml
id: synthetic-person
version: 1.0.0
synthetic: true                       # shown in /actuator/info; must be false for real connectors
soap:
  wsdl: wsdl/person-service.wsdl
  xsd: xsd/person.xsd                 # validates request/response payloads
  service: "{urn:teknuro:example:synthetic-person:v1}PersonService"
  port: "{urn:teknuro:example:synthetic-person:v1}PersonPort"
  soapVersion: "1.1"
  endpointRef: person-service         # NOT a URL; resolved from deployment config (§7.3)
operations:                           # max 2; startup fails if more
  - id: get-person
    http: { method: GET, path: "/api/v1/persons/{personId}" }   # quoted: { } inside a flow mapping
    soapOperation: "{urn:teknuro:example:synthetic-person:v1}GetPerson"
    soapAction: "urn:teknuro:example:synthetic-person:v1#GetPerson"
    request:  { xslt: xslt/get-person.request.xsl,  element: "{urn:teknuro:example:synthetic-person:v1}GetPersonRequest" }
    response: { xslt: xslt/get-person.response.xsl, element: "{urn:teknuro:example:synthetic-person:v1}GetPersonResponse" }
    faults:
      - match: "{urn:teknuro:example:synthetic-person:v1}PersonNotFound"   # detail element QName
        status: 404
        type: person-not-found
    timeouts: { connectMs: 2000, receiveMs: 10000 }
security:
  wsSecurity: usernameToken           # or: none
  passwordType: PasswordText          # open decision, §15
```

**Startup validation, fail-fast.** The runtime refuses to start, and readiness stays down, if any of the following is true:

- A referenced file is missing.
- An XSLT doesn't compile.
- An XSD doesn't compile.
- The OpenAPI file doesn't parse.
- Two operations share a route.
- More than two operations are declared.
- A route isn't in `openapi.yaml`.
- The `endpointRef` has no URL in deployment config.
- The resolved URL isn't on the allowlist.

**Mapping input contract.** The request XSLT receives one normalised JSON document as the string parameter `request`:

```json
{ "operation": "get-person", "path": { "personId": "P000123" }, "query": {}, "body": null }
```

It must output exactly one element: the SOAP body payload, whose root is the operation's `request.element`. The response XSLT receives the SOAP body payload as its context item. It must output a JSON string, using `xml-to-json()` or the JSON output method, that conforms to the OpenAPI 200 response schema.

### 5.2 REST contract, synthetic GetPerson (SYNTHETIC)

`GET /api/v1/persons/{personId}`

- `personId`: string, pattern `^P[0-9]{6}$`.
- **200** `application/json`:
  ```json
  { "personId": "P000123", "givenName": "Ada", "familyName": "Example", "dateOfBirth": "1990-01-31", "email": "ada@example.invalid" }
  ```
- **400 / 404 / 405 / 413 / 415 / 500 / 502 / 504**: `application/problem+json` (§5.3).
- Request header `X-Correlation-ID` is optional. The response always includes it.

Only the operation's own API is served on the main port. There is no generic "call any SOAP operation" endpoint.

### 5.3 Error model (RFC 9457)

```json
{
  "type": "urn:teknuro:bridge:error:upstream-timeout",
  "title": "Upstream SOAP service timed out",
  "status": 504,
  "correlationId": "c0ffee00-...-1234"
}
```

| Situation | Status | `type` suffix |
|---|---|---|
| Path, query or body fails OpenAPI validation | 400 | `invalid-request` (lists field paths and rule only, **never echoes values**) |
| No route matches the path (raw path never echoed) | 404 | `not-found` |
| Route exists, method does not (`Allow` header lists the methods) | 405 | `method-not-allowed` |
| Body over size limit | 413 | `payload-too-large` |
| Wrong `Content-Type` | 415 | `unsupported-media-type` |
| Mapped SOAP Fault (from `faults:`) | as configured | as configured |
| Unmapped SOAP Fault | 502 | `upstream-fault` |
| Upstream response fails XSD validation or is not well-formed or safe XML | 502 | `upstream-invalid-response` |
| Connection refused, reset or TLS handshake failure | 502 | `upstream-unavailable` |
| Connect or receive timeout | 504 | `upstream-timeout` |
| Our request mapping produced invalid XML (a connector bug) | 500 | `mapping-error` |
| Anything else | 500 | `internal-error` |

Error bodies **never** contain SOAP payloads, fault strings, stack traces, upstream hostnames or URLs, or credentials. Upstream `faultstring` is not exposed unless a connector's fault XSLT maps a specific, reviewed field.

### 5.4 SOAP contract (SYNTHETIC)

- Namespace `urn:teknuro:example:synthetic-person:v1`. Document/literal, SOAP 1.1 (open decision, §15).
- `GetPersonRequest(personId)` → `GetPersonResponse(person)`.
- Fault detail `PersonNotFound(personId)`.
- The WSDL and XSD carry a header comment: `SYNTHETIC EXAMPLE – not derived from any real system`.

### 5.5 Operational endpoints

These run on the management port (default `8081`), which is never exposed through the public ingress:

- `/actuator/health/liveness`: process is alive.
- `/actuator/health/readiness`: connector bundle loaded and valid. **It does not call the upstream SOAP service**, to avoid cascading failures and load on the client system.
- `/actuator/prometheus`: metrics.
- `/actuator/info`: runtime version, connector id and version, `synthetic` flag.

No other actuator endpoints are exposed.

---

## 6. Observability

- **Correlation ID.** Inbound `X-Correlation-ID` is accepted only if it matches `^[A-Za-z0-9._-]{1,64}$`. Otherwise a UUIDv4 is generated. The ID goes into MDC, the active span, the response header, and the outbound SOAP HTTP header `X-Correlation-ID`.
- **Logs.** Spring Boot structured logging, `ecs` format, to stdout. Each request produces exactly **one** summary line at INFO with these fields:
  - `correlationId`, `traceId`, `spanId`
  - `connector`, `operation`
  - `http.method`, `http.route` (the template, not the raw path, because path parameters may be personal data), `http.status`
  - `durationMs`, `upstreamDurationMs`, `outcome` (`success|fault|timeout|unavailable|invalid_request|invalid_response|error`)
- **Never logged:**
  - request or response bodies, SOAP envelopes, fault strings
  - header values other than `X-Correlation-ID`, query strings
  - WS-Security tokens, keystore passwords
  - CXF `LoggingFeature` is not on the classpath.
- **Payload logging.** `bridge.logging.payloads=false` by default. Whether an opt-in exists at all is an open decision (§15).
- **Metrics.**
  - `http.server.requests` (Boot built-in).
  - `bridge.soap.calls` timer, tagged `connector`, `operation`, `outcome`.
  - `bridge.connector.info` gauge, tagged `connector`, `version`, `synthetic`.
- **Tracing.** OpenTelemetry via `spring-boot-starter-opentelemetry`, OTLP export configured by environment and off when unset. One server span per request and one child span `soap.call <operation>` around the CXF invoke. Whether W3C `traceparent` is propagated to the upstream is an open decision (§15).

---

## 7. Security requirements

### 7.1 XML hardening

Every XML parse goes through **one** factory, `SecureXml`: CXF StAX, XSD validation, and Saxon input.

- DOCTYPE declarations are **rejected**: `disallow-doctype-decl`, and Woodstox `SUPPORT_DTD=false`.
- External general and parameter entities are off. `ACCESS_EXTERNAL_DTD=""`. `ACCESS_EXTERNAL_SCHEMA` is restricted to the connector bundle through a resource resolver. XInclude is off. `FEATURE_SECURE_PROCESSING` is on.
- CXF StAX limits are set explicitly rather than inherited. Defaults below; open to change, §15:
  - `maxElementDepth` **64** (CXF default 100). Real SOAP payloads rarely pass 30 levels.
  - `maxChildElements` **10 000**.
  - `maxAttributeCount` **100**.
  - `maxTextLength` **1 MiB**.
  - `maxXMLCharacters` **5 MiB**. This bounds the upstream response size, since we hold no stream for large documents.
- Saxon:
  - Input is always a source **pre-parsed by `SecureXml`**.
  - Stylesheets load only from the connector bundle on the classpath.
  - `ALLOW_EXTERNAL_FUNCTIONS=false`, and `xsl:evaluate` is disabled.
  - A `ResourceResolver` refuses every `doc()`, `unparsed-text()`, `collection()` and `xsl:import`/`include` outside the bundle.
- **Do not rely on library defaults.** The Saxon and CXF DTD/XXE defaults are not documented (§3). Tests prove the behaviour.

### 7.2 Input limits (REST side)

- Request body max **256 KiB**, configurable. The connector API is request/response lookups, not bulk transfer.
- JSON nesting depth max **32**, string length max **64 KiB**, via Jackson `StreamReadConstraints`.
- Only `application/json` is accepted for bodies. Unknown properties are rejected (`additionalProperties: false` in the OpenAPI schemas).

### 7.3 Outbound endpoint control

- The SOAP endpoint URL comes **only** from deployment config: `bridge.endpoints.<endpointRef>.url` (environment variable or mounted file).
- At startup it must exactly match an entry in `bridge.outbound.allowed-endpoints` on scheme, host, port and path.
- `https` is required. `http` is allowed only for `localhost` / `127.0.0.1` / `host.docker.internal`, and only under the `local` or `test` Spring profile.
- No request field, header or parameter can affect the destination. The `Host` header is not forwarded.
- HTTP redirects are **not followed** (`AutoRedirect=false`, tested).
- The WSDL is loaded from the bundle and never fetched remotely. `<soap:address>` in the WSDL is ignored in favour of the configured endpoint.

### 7.4 Transport security

- TLS 1.2+ with JDK default cipher suites. The truststore comes from config. Hostname verification stays **on**, with no disable switch.
- mTLS: an optional client keystore from config (path plus password via environment variable or mounted secret file).
- Settings: `bridge.tls.truststore.{path,password,type}` and `bridge.tls.keystore.{path,password,type}` (type defaults to PKCS12). With neither set, the JDK default trust store is used and no client certificate is sent. A store that can't be opened stops startup with a message naming the setting, never the path or password (T19, `SyntheticPersonTlsIT`).

### 7.5 WS-Security

- UsernameToken via `WSS4JOutInterceptor`.
- Username and password come from `bridge.ws-security.username` and `bridge.ws-security.password`, supplied by environment or secret file and never stored in the connector bundle.
- Whether a `Timestamp` is added is open (§15).
- Inbound response security processing: none, because the pilot profile is outbound UsernameToken only.

### 7.6 Secrets

- No secrets in Git, connector bundles, images, logs, metrics, traces or API responses.
- `.gitignore` covers `*.jks`, `*.p12`, `*.pem`, `*.key`, `.env*`.
- Test keystores are **generated at test time** in a temp directory, not committed (proposal, §15).
- Test credentials are obviously fake (`synthetic-user` / generated random).
- Spring Boot's actuator `env`/`configprops` endpoints are not exposed.

### 7.7 Container

- Base image `eclipse-temurin:25-jre` (proposal, §15). Runs as a non-root UID, read-only root filesystem compatible, no shell tools added.
- Only ports 8080 (API) and 8081 (management).

### 7.8 External systems

**No real SOAP endpoints, real credentials or external services are used without explicit approval from the user in the current conversation.** All tests and local runs use WireMock on localhost or in Docker Compose.

---

## 8. Project structure

```
teknuro-soap-bridge/
├── SPEC.md
├── CONSTRAINTS.md                     # quality gates (to be rewritten for Java, see §15)
├── CLAUDE.md                          # points agents at SPEC.md and CONSTRAINTS.md
├── pom.xml                            # parent: Java 25, Boot 4.2 BOM, CXF 4.2.5, Saxon-HE 13.1
├── mvnw, .mvn/wrapper/
├── Dockerfile                         # ARG CONNECTOR; runtime layer + connector layer
├── compose.yaml                       # bridge + WireMock mock SOAP for local dev
├── docs/
│   ├── adr/0001-…md
│   └── connector-authoring.md         # how to build a connector bundle
├── examples/pilot/                    # real pilot inputs (empty; never committed if confidential)
├── bridge-runtime/
│   └── src/
│       ├── main/java/com/teknuro/bridge/
│       │   ├── BridgeApplication.java
│       │   ├── connector/             # bundle loading + startup validation
│       │   ├── http/                  # router, filters (correlation, size), problem+json
│       │   ├── validation/            # OpenAPI request validation
│       │   ├── mapping/               # Saxon XSLT request/response/fault mappers
│       │   ├── soap/                  # CXF Dispatch invoker, WSS4J, TLS, timeouts, allowlist
│       │   ├── xml/                   # SecureXml factory, XSD validator
│       │   └── observability/         # log line, metrics, spans
│       ├── main/resources/application.yaml
│       └── test/java/…                # unit + runtime integration tests (*Test, *IT)
├── bridge-testkit/
│   └── src/main/java/com/teknuro/bridge/testkit/   # GoldenFileRunner, XmlAttackCorpus, LogCanary
│   └── src/main/resources/xml-attacks/             # xxe-file.xml, billion-laughs.xml, …
└── connectors/
    └── synthetic-person/
        ├── README.md                  # SYNTHETIC — not a real client system
        └── src/
            ├── main/resources/connector/synthetic-person/   # §5.1
            └── test/
                ├── java/…             # golden, fault, timeout, E2E tests
                └── resources/
                    ├── golden/get-person/<case>/{request.json, soap-request.xml, soap-response.xml, response.json}
                    └── wiremock/{mappings,__files}/          # also used by compose.yaml
```

---

## 9. Acceptance criteria

### 9.1 First vertical slice (must pass before anything else is built)

Given the synthetic connector and WireMock running locally:

1. `GET /api/v1/persons/P000123` returns **200** with the JSON in §5.2. The body equals `golden/get-person/found/response.json`.
2. Before the call is sent, the outbound SOAP body equals `golden/get-person/found/soap-request.xml` after XML canonicalisation (C14N), and it validates against `person.xsd`.
3. The outbound request carries a UsernameToken header, `SOAPAction`, and `X-Correlation-ID`. WireMock verifies all three.
4. The SOAP response is validated against `person.xsd` before mapping.
5. `GET /api/v1/persons/not-an-id` returns **400** problem+json and makes **no** SOAP call (WireMock verifies zero requests).
6. Each request emits exactly one ECS JSON log line containing `correlationId`, `operation`, `http.status`, `outcome` and `durationMs`. A **canary value** placed in the request and in the mock response appears in **no** log output at any level the default config emits.
7. The response header `X-Correlation-ID` equals the inbound value when one is supplied, and is a UUID otherwise.

### 9.2 MVP complete

| # | Criterion | Proven by |
|---|---|---|
| A1 | `./mvnw -B clean verify` passes from a fresh clone with only JDK 25 and Docker installed | CI |
| A2 | Every JSON→SOAP and SOAP→JSON mapping has ≥ 1 golden case per operation and outcome (found, not found / fault) | Golden tests |
| A3 | OpenAPI file lints clean. Every 200/4xx/5xx body produced in tests validates against it. | Contract tests |
| A4 | Every outbound request and every mock response in tests validates against the connector XSD. The WSDL parses with CXF. | WSDL/XSD tests |
| A5 | Mapped fault → configured status. Unmapped fault → 502. Fault string never appears in the response or logs. | Fault tests |
| A6 | Receive timeout → 504 within `receiveMs + 1s`. A trickling upstream is cut off by the overall deadline → 504 within `connectMs + receiveMs + 1s` (ADR-0009). Connect refused → 502. Connection reset or empty response → 502. No retry happens: WireMock sees exactly one request. | Timeout and failure tests |
| A7 | XML attacks are rejected without file or network access or memory blow-up: XXE (file and http), parameter-entity XXE, billion laughs, quadratic blowup, any DOCTYPE, depth > limit, oversized response, XInclude. Each is checked in an upstream response **and** against our own parser factory. | XML security tests |
| A8 | Request body > limit → 413. JSON depth > limit → 400. | Input limit tests |
| A9 | No config path lets a caller change the destination. A non-allowlisted endpoint config fails startup. A redirect from the upstream is not followed. | Allowlist tests |
| A10 | TLS: an untrusted server cert fails (502). mTLS: the mock requiring a client cert succeeds with a keystore and fails without one. | TLS tests (WireMock HTTPS) |
| A11 | Canary tests (§9.1-6) pass for success, fault, timeout, invalid-request and invalid-response paths. Password and UsernameToken don't appear in logs. | Log canary tests |
| A12 | Liveness UP. Readiness UP with a valid bundle; an invalid bundle is never ready: startup fails fast, the context doesn't start and the process exits non-zero (Q6, approved 2026-12-14). Prometheus exposes `bridge.soap.calls`. A span `soap.call get-person` is recorded. | Actuator/observability tests |
| A13 | `docker build` produces an image that starts as non-root and answers readiness. `docker compose up` gives a working local stack against the mock. | Container smoke test |
| A14 | ADR-0001…0010 exist with sources. `docs/connector-authoring.md` explains the bundle. | Review |
| A15 | Adding a second operation to the synthetic connector needs **no** change in `bridge-runtime` | Review of the diff |

---

## 10. Testing strategy

Test-driven: each behaviour starts as a failing test. JUnit 5, AssertJ, Spring Boot Test, WireMock 3. Unit tests (`*Test`) run in Surefire and integration tests (`*IT`) in Failsafe.

| Required test | Level | Where | How |
|---|---|---|---|
| Unit | unit | `bridge-runtime/src/test` | Router, correlation filter, fault matcher, allowlist, error mapping, config binding. No Spring context where avoidable. |
| Golden JSON→SOAP / SOAP→JSON | unit (Saxon only) | connector module, `GoldenFileRunner` from testkit | Compare against golden files: XML after C14N, JSON parsed and compared structurally. Update only with `-Dgolden.update=true`. **Never in CI.** Golden diffs are reviewed like code. |
| OpenAPI and JSON input validation | integration | runtime + connector | Valid, missing, wrong pattern, extra property, wrong type, too deep, too large. Every response body is checked against OpenAPI. OpenAPI lint in the build. |
| WSDL/XSD validation | unit + integration | connector | WSDL loads in CXF. Golden request and response XML validate against the XSD. Invalid upstream response → 502. |
| SOAP Fault mapping | integration | connector | WireMock returns a SOAP 1.1 fault with and without known detail. |
| Timeout / connection failure | integration | runtime | WireMock `fixedDelay`, `Fault.CONNECTION_RESET_BY_PEER`, `EMPTY_RESPONSE`, closed port. Asserts status, elapsed time and one request only. |
| XML security | unit + integration | testkit corpus, runtime tests | Corpus run against `SecureXml` directly and as upstream responses. Asserts rejection, no outbound connection (local canary HTTP server sees nothing), no file read, bounded time and memory. |
| Sensitive data not logged | integration | testkit `LogCanary` | Capture all appender output. Assert the canary, password and token are absent. |
| End-to-end | integration | connector `SyntheticPersonE2EIT` | `@SpringBootTest(webEnvironment=RANDOM_PORT)` over real HTTP to WireMock on real HTTP/HTTPS. Covers the §9.1 slice. |
| Container smoke | CI | `scripts/smoke.sh` | Build the image, run it with compose plus WireMock, curl readiness and one GET. |
| **Spikes** (first, throwaway or kept as tests) | integration | runtime | (1) CXF 4.2.5 on Boot 4.2 boots. (2) `Dispatch<Source>` + WSS4J UsernameToken + schema validation work together. (3) The `java.net.http` conduit honours ReceiveTimeout. (4) Saxon-HE `json-to-xml`/`xml-to-json` and resolver lockdown. |

No coverage percentage is set for the MVP. Coverage is measured and held as a ratchet once the slice exists (see CONSTRAINTS.md).

---

## 11. Commands

```bash
# Full clean build + all tests (CI gate)
./mvnw -B clean verify

# Unit tests only, runtime
./mvnw -B -pl bridge-runtime test

# Connector tests (golden, fault, E2E) incl. upstream modules
./mvnw -B -pl connectors/synthetic-person -am verify

# Regenerate golden files after an intentional mapping change (local only, review the diff)
./mvnw -B -pl connectors/synthetic-person -am test -Dgolden.update=true

# Build image for one connector
docker build --build-arg CONNECTOR=synthetic-person -t teknuro-soap-bridge:synthetic-person-dev .

# Local stack: bridge + mock SOAP service
docker compose up --build
curl -s -H 'X-Correlation-ID: demo-1' http://localhost:8080/api/v1/persons/P000123

# Security scans (installed per CONSTRAINTS.md)
gitleaks git --redact --no-banner
trivy fs --scanners vuln --severity HIGH,CRITICAL --exit-code 1 .
trivy image --severity HIGH,CRITICAL --ignore-unfixed --exit-code 1 teknuro-soap-bridge:synthetic-person-dev
```

---

## 12. Code style

- Java 25. Packages under `com.teknuro.bridge`. Constructor injection only. Records for config and value types. No Lombok.
- Config binds via `@ConfigurationProperties` records with validation, and fails fast on startup.
- Exceptions are mapped once, in one `@RestControllerAdvice`, to problem+json. No catch-and-log-and-rethrow.
- Never log a payload, header value or exception message that could contain upstream content. Log the exception **class** and the outcome.
- Formatting: Spotless with google-java-format (proposed; a new build plugin needs approval).

```java
/**
 * Maps a transport failure to the bridge error model. Never carries upstream content.
 * Matches the FIRST cause: the root cause differs per conduit (ADR-0009).
 */
static BridgeError fromTransportFailure(WebServiceException failure) {
    return switch (failure.getCause()) {
        case HttpTimeoutException e -> BridgeError.UPSTREAM_TIMEOUT;      // 504
        case ConnectException e     -> BridgeError.UPSTREAM_UNAVAILABLE;  // 502
        case IOException e          -> BridgeError.UPSTREAM_UNAVAILABLE;  // 502: reset, empty response, TLS
        case null, default          -> BridgeError.INTERNAL;              // 500
    };
}
```

---

## 13. Boundaries

**Always**
- Write the failing test first. Run `./mvnw -B verify` before every commit.
- Route every XML parse through `SecureXml`.
- Keep connector-specific content out of `bridge-runtime`.
- Label synthetic artefacts as synthetic.
- Record significant decisions as ADRs with official-doc sources.
- Use WireMock or localhost for every test.

**Ask first**
- Adding a dependency or Maven plugin not listed in §3.
- Changing the error model, the connector manifest schema, or the OpenAPI contract of a delivered connector.
- Raising any XML or JSON limit.
- Adding a WS-Security mechanism.
- Changing the base image.
- Anything touching CI configuration.
- Committing anything under `examples/pilot/`.

**Never**
- Call a real SOAP endpoint or use real credentials without explicit approval in the current conversation.
- Accept a destination URL, host or path from an API caller.
- Enable DTDs, external entities, `xsl:evaluate`, external functions or redirect following.
- Log or return payloads, fault strings, tokens or passwords by default.
- Commit secrets, keystores or client data.
- Add a database, queue, retry, cache or multi-call orchestration in the MVP.
- Skip, disable or weaken a test or security check to make the build pass.
- Claim that the synthetic connector proves compatibility with a real system.

---

## 14. Risks

| Risk | Mitigation |
|---|---|
| ~~CXF 4.2.5 isn't confirmed against Boot 4.2 or Spring 7.1~~ | **Closed by T1:** works on Boot 4.2.0 / Spring 7.1.0. `CxfBootSpikeIT` stays as a regression test (ADR-0001). |
| ~~`Dispatch<Source>` with WSS4J and schema validation isn't explicitly documented~~ | **Closed by T2:** all of it works. Switch on `thread.local.request.context` **after** the shared settings (ADR-0002). |
| CXF's `PhaseInterceptorChain` logs client faults at WARN, and outbound schema-validation faults include the payload value (found in T2) | T9 turns that logger off and proves it with a log-canary test (C12). |
| ~~`java.net.http` conduit timeout gaps (documented by CXF)~~ | **Disproved by T3:** ReceiveTimeout is honoured; keep the default conduit (ADR-0009). |
| ReceiveTimeout only limits read inactivity, so a trickling upstream can hold a request open (found in T3) | `SoapInvoker` enforces one overall deadline per call, `connectMs + receiveMs` → 504, with a test in T9 (ADR-0009). |
| A Saxon lockdown setting gets dropped in a refactor (T4 showed each guards a different attack) | All five settings live in `SecureXml`. `XmlSecurityTest` covers every attack they stop, and a test asserts all five are set (T5, ADR-0003). |
| Saxon/CXF DTD and XXE defaults aren't documented | Pre-parse with `SecureXml`. The attack corpus proves the behaviour. |
| The synthetic connector hides real-world WSDL quirks: multiple parts, RPC/encoded, MTOM, SOAP 1.2 faults | Stated as a non-claim. Re-run the spec review when the pilot WSDL arrives. |

---

## 15. Decisions that need your input

1. **Pilot WSDL and WS-Security details.** When will a real (or anonymised) pilot WSDL be available? Until then everything is synthetic.
2. **UsernameToken.** `PasswordText` (over TLS) or `PasswordDigest`? Include a `Timestamp` header? *Proposed: PasswordText with Timestamp; change when the pilot is known.*
3. **SOAP version** for the synthetic service: 1.1 or 1.2? *Proposed: 1.1.*
4. **Payload logging opt-in.** No opt-in at all for the MVP, or an opt-in flag (`bridge.logging.payloads=true`) that is refused under the `prod` profile? *Proposed: no opt-in in the MVP; simplest and safest.*
5. **Resolved 2026-12-14: networknt `json-schema-validator` 3.0.9 (ADR-0004).** ~~OpenAPI runtime validator library~~ (new dependency): `com.atlassian.oai:swagger-request-validator-core` vs `com.networknt:json-schema-validator` on schemas extracted from the OpenAPI file. *Proposed: decide in ADR-0004 after checking which supports OpenAPI 3.1 and Jackson 3.*
6. **Limits.** Request body 256 KiB, JSON depth 32, XML depth 64, upstream response 5 MiB, timeouts 2 s connect / 10 s receive. Acceptable?
7. **Resolved 2026-12-14: both, configurable (Q10, T21).** ~~Trace propagation.~~ W3C `traceparent` plus `X-Correlation-ID`; `bridge.tracing.propagate-upstream=false` sends only the correlation id (ADR-0010).
8. **Resolved 2026-12-14: yes (T19).** ~~Test certificates for TLS and mTLS tests.~~ Generated at test time with `keytool` by the testkit's `TestCertificates`, in a temp directory; nothing committed, no new dependency.
9. **Base image resolved 2026-12-14: `eclipse-temurin:25-jre` (Q11, T22).** ~~Base image and registry.~~ The run stage applies Ubuntu security updates at build time (`apt-get upgrade`, no new packages) so fixed CVEs don't ship before Temurin rebuilds (C16). *Still open:* where images are pushed.
10. **CI platform.** GitHub Actions, or something else?
11. **Second operation.** Should the synthetic connector get a second operation (for example `FindPersons`) to prove multi-operation routing, or stay at one until the pilot?
12. **CONSTRAINTS.md.** The earlier constraints interview was answered for Node/TypeScript before the stack became Java. It needs re-running for Maven, Surefire/Failsafe, gitleaks, Trivy and OpenAPI lint.
