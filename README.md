# Teknuro SOAP Bridge

A stateless runtime that exposes one client SOAP service as a small REST/JSON API. Each connector is a bundle of
contract files and XSLT mappings; the runtime validates requests against OpenAPI, maps them to SOAP with XSLT,
calls the service over (m)TLS with WS-Security UsernameToken, validates the response against the XSD and maps it
back. Errors are RFC 9457 problem+json, logs are structured and never contain payloads.

Java 25, Spring Boot 4.2, Apache CXF 4.2, Saxon-HE 13 (ADR-0001). See [SPEC.md](SPEC.md) and
[CONSTRAINTS.md](CONSTRAINTS.md).

## Modules

| Module | What |
|---|---|
| `bridge-runtime` | The application: bundle loading, validation, XSLT, SOAP client, errors, observability |
| `bridge-testkit` | Test support: golden-file runner, XML attack corpus, throwaway TLS certificates |
| `connectors/synthetic-person` | A **SYNTHETIC** example connector (two operations) |

## Build and test

```sh
export JAVA_HOME=/path/to/jdk-25
./mvnw -B clean verify          # all unit, golden, contract and integration tests (WireMock, localhost only)
scripts/check.sh task           # the task-end gate: floor guard, secrets, tests, required test counts
scripts/check.sh full           # + OpenAPI lint, XSD checks, history secrets scan, Trivy, image build, smoke
```

## Run locally

```sh
BRIDGE_WS_SECURITY_PASSWORD=any-value docker compose up --build
curl -s localhost:8080/api/v1/persons/P000123          # SYNTHETIC data from the WireMock mock
curl -s localhost:8081/actuator/health/readiness       # management port
```

Use `BRIDGE_HTTP_PORT` / `BRIDGE_MGMT_PORT` if 8080/8081 are taken.

## Docs

- [Writing a connector](docs/connector-authoring.md)
- Architecture decisions: [docs/adr](docs/adr) (ADR-0001 … ADR-0010)
