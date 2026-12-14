# Teknuro SOAP Bridge

[![CI](https://github.com/Teknuro/teknuro-soap-bridge/actions/workflows/ci.yml/badge.svg)](https://github.com/Teknuro/teknuro-soap-bridge/actions/workflows/ci.yml)
[![License: EUPL-1.2](https://img.shields.io/badge/license-EUPL--1.2-blue.svg)](LICENSE)
![Java 25](https://img.shields.io/badge/Java-25-orange.svg)
![Spring Boot 4.2](https://img.shields.io/badge/Spring%20Boot-4.2-6db33f.svg)
![SOAP 1.1](https://img.shields.io/badge/SOAP-1.1%20doc%2Flit-555.svg)

A stateless runtime that exposes one SOAP service as a small, validated REST/JSON API. You describe the service
in a **connector bundle** (OpenAPI, WSDL/XSD, XSLT mappings and a short manifest); the runtime does the rest:
request validation, mapping, the SOAP call with WS-Security over (m)TLS, response validation, error mapping and
observability. Adding a connector needs no Java code.

Maintained by [Teknuro](https://www.teknuro.com) as an independent open-source project.

## Why

Integration platforms, scripts and modern services speak REST/JSON. Many back-office systems still only expose
SOAP, with WS-Security and strict XSDs. Every team that has to call such a system writes the same glue: WSDL
stubs, ad-hoc XML handling, retries, logging that leaks payloads, error codes nobody can act on.

The bridge replaces that glue with one hardened, tested runtime and a declarative bundle per service. Use it when:

- a REST/JSON consumer has to call a SOAP service you don't control;
- you want the contract on both sides to be explicit and validated (OpenAPI in, XSD out);
- payloads may contain personal data, so nothing may be logged, and XML must be parsed safely;
- you need predictable errors (RFC 9457 problem+json), timeouts and telemetry without writing them per service.

It is **not** a general ESB, an API gateway or a SOAP server: it hosts no SOAP endpoint, routes one connector
per process, and has no inbound authentication of its own (it is meant to sit behind your ingress or gateway).

## How it works

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/diagrams/architecture.dark.png">
  <img alt="Runtime architecture: a REST client goes through your ingress to the request validator, the XSLT mapper and the SOAP invoker, which calls the SOAP service with WS-Security over (m)TLS. The connector bundle feeds the validator and mapper; SecureXml parses and XSD-checks the response; telemetry receives logs and spans." src="docs/diagrams/architecture.light.png">
</picture>

One request, end to end:

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/diagrams/request-sequence.dark.png">
  <img alt="Request sequence: REST client to BridgeController, which validates with RequestValidator, maps with XsltMapper, and calls the SOAP service through SoapInvoker; the response is safely parsed, XSD-checked and mapped back to JSON." src="docs/diagrams/request-sequence.light.png">
</picture>

Both diagrams are also available as interactive pages with guided views, path tracing and export:
[architecture](docs/diagrams/architecture.html) and [request sequence](docs/diagrams/request-sequence.html)
(download and open locally; GitHub shows HTML as source). Their sources are the `.json` files next to them,
rendered with [Archify](https://github.com/tt-a1i/archify).

- **Validation first.** Path, query and JSON body are checked against the connector's `openapi.yaml` before any
  mapping or SOAP call. Violations name the field and the rule, never the value.
- **Mapping in XSLT 3.0** (Saxon-HE, locked down: no file, network or environment access). The request mapping
  turns the normalised request into the SOAP body payload; the response mapping turns the payload into JSON.
- **XML handled in one hardened place.** DOCTYPEs, external entities and XInclude are rejected; depth, size and
  text limits are enforced; both payloads are validated against the connector's XSD.
- **One SOAP call per request**, with a connect timeout, a receive timeout and an overall deadline. No retries,
  no redirects. The endpoint comes only from deployment config and must be on an allowlist.

| Module | Purpose |
|---|---|
| `bridge-runtime` | The Spring Boot application: bundle loading, validation, XSLT, SOAP client, errors, observability |
| `bridge-testkit` | Test support: golden-file runner, XML attack corpus, throwaway TLS certificates |
| `connectors/synthetic-person` | A **synthetic** example connector with two operations (all data invented) |

Design decisions are recorded in [docs/adr](docs/adr) (ADR-0001 … ADR-0010). The full specification is
[SPEC.md](SPEC.md); the quality bar that every change must meet is [CONSTRAINTS.md](CONSTRAINTS.md).

## Features

- Declarative connectors: `connector.yaml`, `openapi.yaml`, WSDL, XSD, two XSLTs per operation (up to 2 operations)
- Request validation against OpenAPI 3.1: parameters and JSON bodies, `additionalProperties: false`, local `$ref`s only
- Body limits: 256 KiB (413), `application/json` only (415), JSON depth 32 and strings 64 KiB (400)
- SOAP 1.1 document/literal via Apache CXF `Dispatch` (no generated stubs)
- WS-Security UsernameToken (PasswordText + Timestamp) via WSS4J
- TLS with a configurable truststore and optional mTLS client keystore; hostname verification cannot be disabled
- Outbound endpoint allowlist; `https` required outside local/test profiles; redirects never followed
- SOAP Fault mapping per connector (`faults:` → status and problem type)
- RFC 9457 `application/problem+json` for every error, with a correlation ID
- One structured (ECS JSON) log line per request, with no payloads, path values or credentials
- OpenTelemetry tracing (`soap.call <operation>` span, W3C `traceparent` to the upstream) and Prometheus metrics
- Liveness, readiness and info on a separate management port
- Container image: JRE only, non-root, read-only root filesystem compatible, connector as its own layer

## Prerequisites

- **JDK 25** (Temurin or any OpenJDK build). The Maven Wrapper is included; no separate Maven install is needed.
- **Docker** with Compose v2, for the local stack, the image build and the full check.
- For `scripts/check.sh full` only: `gitleaks` 8.30.1, `trivy` 0.77.0 and `xmllint` (libxml2).

## Build and test

```sh
git clone https://github.com/Teknuro/teknuro-soap-bridge.git
cd teknuro-soap-bridge
export JAVA_HOME=/path/to/jdk-25

./mvnw -B clean verify        # unit, golden, contract and integration tests (WireMock on localhost only)
scripts/check.sh task         # + floor guard, staged secret scan, required test counts
scripts/check.sh full         # + OpenAPI lint, XSD checks, history secret scan, Trivy, image build, smoke test
```

`scripts/check.sh` reads `JAVA_HOME`, or a JDK path from a local, gitignored `.java-home` file.

## Run locally

The compose stack runs the bridge with the synthetic connector against a WireMock SOAP mock.

```sh
cp .env.example .env            # placeholder values; edit if ports 8080/8081 are taken
docker compose up --build
```

```sh
# Get a person (synthetic data)
curl -s localhost:8080/api/v1/persons/P000123
# {"personId":"P000123","givenName":"Ada","familyName":"Example","dateOfBirth":"1990-01-31","email":"ada@example.invalid"}

# Search with a JSON body
curl -s -H 'Content-Type: application/json' -d '{"familyName":"Example"}' localhost:8080/api/v1/persons/search

# Health and metrics on the management port
curl -s localhost:8081/actuator/health/readiness
curl -s localhost:8081/actuator/prometheus | grep bridge_soap_calls
```

To build the image on its own: `docker build --build-arg CONNECTOR=synthetic-person -t teknuro-soap-bridge:local .`

## Configuration

Deployment settings are Spring Boot properties, so each can also be set as an environment variable
(`bridge.ws-security.password` → `BRIDGE_WS_SECURITY_PASSWORD`). Secrets belong in the environment or a mounted
secret file, never in a bundle or image.

| Property | Default | Meaning |
|---|---|---|
| `bridge.connector.id` | — | Which connector bundle on the classpath to load |
| `bridge.endpoints.<endpointRef>.url` | — | The SOAP endpoint for the bundle's `endpointRef` |
| `bridge.outbound.allowed-endpoints[n]` | — | Must contain that exact URL, or startup fails |
| `bridge.ws-security.username`, `.password` | — | UsernameToken credentials (when the bundle uses `usernameToken`) |
| `bridge.tls.truststore.{path,password,type}` | JDK trust store | Trust for the upstream's certificate (`type` defaults to PKCS12) |
| `bridge.tls.keystore.{path,password,type}` | none | Client certificate for mTLS |
| `bridge.http.max-body-bytes` | `262144` | Request body limit |
| `bridge.tracing.propagate-upstream` | `true` | Send W3C `traceparent` to the SOAP service |
| `management.server.port` | `8081` | Management (actuator) port |
| `management.opentelemetry.tracing.export.otlp.endpoint` | unset | OTLP span export; nothing is exported while unset |
| `management.tracing.sampling.probability` | `0.1` | Trace sampling ratio for traces the bridge starts |

`http://` endpoints are accepted only for `localhost`, `127.0.0.1` or `host.docker.internal` under the `local` or
`test` Spring profile; everything else must be `https://`.

## Anatomy of a connector

A connector is a folder of plain files on the classpath. This is the synthetic example:

```text
connector/synthetic-person/
├── connector.yaml                       # id, WSDL service/port, endpointRef, operations, faults, timeouts
├── openapi.yaml                         # the REST contract: requests are validated against it
├── wsdl/person-service.wsdl             # loaded by CXF Dispatch (no generated stubs)
├── xsd/person.xsd                       # validates both SOAP payloads
└── xslt/
    ├── get-person.request.xsl           # normalised request → SOAP body payload
    ├── get-person.response.xsl          # SOAP body payload → JSON
    ├── search-persons.request.xsl
    └── search-persons.response.xsl
```

Each operation in `connector.yaml` ties these together:

```yaml
- id: get-person
  http: { method: GET, path: "/api/v1/persons/{personId}" }
  soapOperation: "{urn:teknuro:example:synthetic-person:v1}GetPerson"
  request:  { xslt: xslt/get-person.request.xsl,  element: "{urn:teknuro:example:synthetic-person:v1}GetPersonRequest" }
  response: { xslt: xslt/get-person.response.xsl, element: "{urn:teknuro:example:synthetic-person:v1}GetPersonResponse" }
  faults:
    - match: "{urn:teknuro:example:synthetic-person:v1}PersonNotFound"
      status: 404
      type: person-not-found
  timeouts: { connectMs: 2000, receiveMs: 10000 }
```

To write your own connector, see [docs/connector-authoring.md](docs/connector-authoring.md).

## Error handling

Every error is `application/problem+json` (RFC 9457) with a fixed title, the status and the request's correlation ID.
Bodies never contain payloads, fault strings, stack traces, upstream hosts or credentials.

```json
{
  "type": "urn:teknuro:bridge:error:upstream-timeout",
  "title": "Upstream SOAP service timed out",
  "status": 504,
  "correlationId": "c0ffee00-0000-4000-8000-000000001234"
}
```

Where in the pipeline each error comes from:

```mermaid
flowchart LR
    req([HTTP request]) --> route{route?}
    route -- no path --> e404[404 not-found]
    route -- wrong method --> e405[405 method-not-allowed]
    route --> body{body ok?}
    body -- not JSON --> e415[415 unsupported-media-type]
    body -- too large --> e413[413 payload-too-large]
    body -- malformed, too deep --> e400
    body --> oas{OpenAPI valid?}
    oas -- no --> e400[400 invalid-request]
    oas --> xslt{request XSLT valid?}
    xslt -- no --> e500[500 mapping-error]
    xslt --> call{SOAP call}
    call -- deadline --> e504[504 upstream-timeout]
    call -- refused, reset, TLS --> e502a[502 upstream-unavailable]
    call -- fault --> fault{listed in faults:?}
    fault -- yes --> emap[configured status]
    fault -- no --> e502b[502 upstream-fault]
    call --> resp{safe and XSD-valid?}
    resp -- no --> e502c[502 upstream-invalid-response]
    resp --> ok([200 JSON])
```

| Status | `type` suffix | When |
|---|---|---|
| 400 | `invalid-request` | Path, query or body breaks the OpenAPI contract (adds `errors[]` with field path and rule) |
| 404 | `not-found` | No route matches |
| 405 | `method-not-allowed` | Route exists, method doesn't (`Allow` header set) |
| 413 | `payload-too-large` | Body over the limit |
| 415 | `unsupported-media-type` | Body not `application/json` |
| as configured | as configured | SOAP Fault listed in the connector's `faults:` |
| 502 | `upstream-fault` | Any other SOAP Fault |
| 502 | `upstream-invalid-response` | Response not well-formed, unsafe or not XSD-valid |
| 502 | `upstream-unavailable` | Connection refused or reset, empty response, TLS failure |
| 504 | `upstream-timeout` | Connect, receive or overall deadline exceeded |
| 500 | `mapping-error` | The connector's request mapping produced invalid XML (a connector bug) |
| 500 | `internal-error` | Anything else |

Clients can send `X-Correlation-ID` (`[A-Za-z0-9._-]{1,64}`); otherwise a UUID is generated. It is echoed in the
response, logged and sent to the SOAP service.

## Limitations

- One connector per process, at most two operations per connector.
- Tested with SOAP 1.1 document/literal. RPC/encoded, MTOM/attachments and SOAP 1.2 faults are not supported or not tested.
- WS-Security is outbound UsernameToken only; no signatures, encryption or SAML.
- No inbound authentication or rate limiting: run it behind an ingress or API gateway.
- The only connector in this repository is synthetic. The runtime has not yet been validated against a real
  production SOAP service; treat version 0.x as early.
- XML attacks are proven against the hardened parser itself; only the depth limit also has an end-to-end
  upstream-response test.
- Requests are sent unchunked (with `Content-Length`); payloads are bounded by the body limit.

## Project status

Version 0.1.0 is the first public release. See [CHANGELOG.md](CHANGELOG.md) for what it contains.

## Contributing and security

Contributions are welcome: read [CONTRIBUTING.md](CONTRIBUTING.md) first. To report a vulnerability, follow
[SECURITY.md](SECURITY.md) and don't open a public issue.

## License

Copyright 2026 Teknuro B.V. Licensed under the [European Union Public Licence v. 1.2](LICENSE) (EUPL-1.2).
Third-party dependencies keep their own licences; see [NOTICE](NOTICE) and
[docs/third-party-licenses.md](docs/third-party-licenses.md).
