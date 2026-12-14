# Changelog

All notable changes to this project are documented in this file. The format is based on
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to
[Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [0.1.0] - 2026-12-14

First public release.

### Added

- Runtime that loads one connector bundle (`connector.yaml`, OpenAPI 3.1, WSDL, XSD, XSLT) and fails fast on any
  invalid bundle.
- Request validation against OpenAPI 3.1: path and query parameters and JSON bodies; body limits (256 KiB, JSON
  depth 32, strings 64 KiB) with 413 and 415 responses.
- XSLT 3.0 mappings on a locked-down Saxon-HE; hardened XML parsing with XSD validation of request and response.
- SOAP calls through Apache CXF `Dispatch` with WS-Security UsernameToken, connect/receive timeouts and an overall
  deadline; no retries, no redirects; outbound endpoint allowlist.
- TLS with a configurable truststore and optional mTLS keystore; hostname verification always on.
- SOAP Fault mapping per connector and RFC 9457 problem+json errors with correlation IDs.
- Structured ECS JSON logging (one line per request, no payloads), OpenTelemetry tracing with W3C `traceparent`
  propagation, Prometheus metrics, and health/readiness/info on a separate management port.
- Synthetic example connector `synthetic-person` with `GET /api/v1/persons/{personId}` and
  `POST /api/v1/persons/search`.
- Container image (JRE only, non-root, read-only root filesystem compatible) and a compose stack with a WireMock mock.
- Quality gates: `scripts/check.sh` (floor guard, required test counts, OpenAPI lint, XSD checks, gitleaks, Trivy,
  container smoke test) and GitHub Actions CI.
- Architecture decision records ADR-0001 to ADR-0010 and a connector authoring guide.
- Licensed under EUPL-1.2.

### Fixed

- SOAP requests larger than 4 KB failed with a 502 because of chunked transfer; requests are now sent with a
  `Content-Length`.
- Client-supplied `tracestate` and `baggage` headers are no longer forwarded to the SOAP service.

[Unreleased]: https://github.com/Teknuro/teknuro-soap-bridge/compare/v0.1.0...HEAD
[0.1.0]: https://github.com/Teknuro/teknuro-soap-bridge/releases/tag/v0.1.0
