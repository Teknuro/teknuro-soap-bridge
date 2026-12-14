# ADR-0004: Contract-first OpenAPI per connector, validated with networknt json-schema-validator 3.x

- **Status:** Accepted (validator chosen by the user 2026-12-14; implemented in T11)
- **Evidence:** `RequestValidatorTest`, `SyntheticPersonRestContractIT`, `ConnectorBundleLoaderTest`

## Context

Each connector publishes an `openapi.yaml` (OpenAPI 3.1). Requests must be checked against it before any mapping or SOAP call, and a 400 must name the field and the rule, **never the submitted value** (SPEC §5.3). Responses produced in tests must match the published schemas (CONSTRAINTS C6). The runtime is on Spring Boot 4.2, which uses Jackson 3 (`tools.jackson`).

Two candidates were compared on 2026-12-14:

| | Atlassian `openapi-request-validator-core` 3.0.0 | networknt `json-schema-validator` 3.0.9 |
|---|---|---|
| Coordinates | Renamed from `swagger-request-validator-core`; the old artifact's 3.0.0 is a relocation stub | `com.networknt:json-schema-validator` |
| Jackson | Jackson 2 (`com.fasterxml`), no Jackson 3 line | Jackson 3 (`tools.jackson` 3.1.8, same as Boot 4.2) |
| OpenAPI 3.1 | "Supported, with gaps" | `Dialects.getOpenApi31()`; 100% of the JSON Schema 2020-12 test suite |
| Extra libraries | swagger-parser, networknt 2.0.1 (Jackson 2), caffeine, jsr305 | `com.ethlo.time:itu`, `jackson-dataformat-yaml` 3 |
| Errors | Message keys; some default texts quote the value | Instance location, keyword, message key |
| Remote `$ref` | Ref resolution on by default; no documented restriction | Loader with `fetchRemoteResources(false)` and allow/block predicates |
| Scope | Path matching plus parameter and body validation | JSON Schema only; we match paths ourselves (Spring MVC already does) |

## Decision

Use **`com.networknt:json-schema-validator` 3.0.9** with the OpenAPI 3.1 dialect, in `RequestValidator`:

- It is built once per bundle at startup from the bundle's `openapi.yaml`. Every manifest route must exist there, or the bundle fails to load.
- The document is registered under a fixed IRI. The schema loader has `fetchRemoteResources(false)` and **blocks every other IRI**. Each parameter schema is resolved once at load, so a `$ref` outside the document fails at startup and is never fetched.
- Path and query parameters are validated (header parameters are skipped: `CorrelationIdFilter` owns `X-Correlation-ID`). A value is checked as a string first; only on a `type` error is it retried as a JSON number or boolean.
- A violation is `{path: "<in>.<name>", rule: <JSON Schema keyword>}`, built from the parameter name and `Error.getKeyword()`. The library's message text is never used, so no value can reach a response.
- Format assertions are on. Evaluation is capped per request (10 000 steps, depth 32).
- **Request bodies (T17):** an operation's `requestBody` must offer `application/json` only (anything else fails at load). Its schema is resolved eagerly at load (`Schema.initializeValidators()`, nested `$ref`s included), so a remote `$ref` fails at startup. A body violation is `{path: "body" + schema-defined property path, rule}`, e.g. `body.filter.tag`/`type`; an unknown property is reported on its parent object (`body`, `additionalProperties`), so its client-chosen name never appears. A missing required body is `body`/`required`. Size (413), media type (415), JSON depth 32 and strings of 64 KiB are enforced before validation by `RequestBodyReader` (SPEC §7.2).

## Consequences

- No Jackson 2 on the classpath; two extra jars (`itu`, `jackson-dataformat-yaml`).
- Path matching stays in Spring MVC (`OperationRouter`). Parameter typing is our ~10 lines.
- `ProblemAdvice` maps `InvalidRequestException` to 400 `invalid-request` with `errors[]`, plus the upstream, mapping and internal errors of SPEC §5.3. Every body validates against the published `Problem` schema.
- **Mutation-checked:**
  - re-enabling remote fetch: a canary server receives a request and the test fails;
  - dropping the typed retry fails the integer cases;
  - a problem body missing `title` fails the published-schema check;
  - skipping validation in the pipeline fails the 400 test.
- Spring's own 404/405 responses are problem+json since T13 (ADR-0008).
- 3.0.9 flags behaviour changes in its release notes (stricter `date-time` with `itu`, enum and `nullable` handling). Version bumps must keep `RequestValidatorTest` and the contract tests green.

## Sources

- networknt json-schema-validator: https://github.com/networknt/json-schema-validator (releases, `doc/openapi.md`, `doc/upgrading.md`, `doc/compatibility.md`, `doc/error-reference.md`)
- Maven Central metadata: https://repo.maven.apache.org/maven2/com/networknt/json-schema-validator/maven-metadata.xml and https://repo.maven.apache.org/maven2/com/atlassian/oai/openapi-request-validator-core/maven-metadata.xml
- Atlassian openapi-request-validator (renamed): https://github.com/atlassian/openapi-request-validator (README, `docs/OPENAPIv3.md`, `docs/FEATURES.md`)
- OpenAPI 3.1: https://spec.openapis.org/oas/v3.1.0
