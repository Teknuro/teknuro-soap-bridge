# ADR-0005: Each connector is its own Maven module and its own image layer

- **Status:** Accepted (decided by the user at spec time; implemented in T6–T8, T18, T22)
- **Evidence:** `SyntheticPersonBundleTest`, `ConnectorBundleLoaderTest`, commit `69bd075` (T18: second operation, zero `bridge-runtime` diff), `scripts/smoke.sh` (T22)

## Context

The bridge serves one client SOAP service per deployment. Connectors differ (WSDL, XSD, mappings, routes), the runtime doesn't. Mixing connector content into the runtime would make every new connector a runtime change, a review of security-sensitive code and a new runtime release. SPEC §4.2 also requires that a connector carries no Java production code.

## Decision

- **Module per connector:** `connectors/<connector-id>/` is a Maven module that depends on `bridge-runtime` (scope `provided`) and `bridge-testkit` (scope `test`). Its jar holds only resources under `connector/<connector-id>/` (manifest, OpenAPI, WSDL, XSD, XSLT). Tests and goldens stay in the module.
- **One connector per process:** `bridge.connector.id` selects the bundle on the classpath at startup (`ConnectorBundleLoader.classpathRoot`). The loader validates it fully and fails fast if anything is wrong (SPEC §5.1, Q6).
- **Image layering:** the runtime is a Spring Boot executable jar with `PropertiesLauncher` (classifier `exec`, `layout=ZIP`). The image copies it to `/app/bridge.jar` and the connector jar to `/app/connectors/` as a separate layer, loaded through `-Dloader.path=/app/connectors`. A new connector version rebuilds only that layer. The plain runtime jar stays what connector modules compile against.

## Consequences

- Adding an operation is a connector-only change: T18 added `search-persons` without touching `bridge-runtime/` (A15).
- A connector author works from `docs/connector-authoring.md` and never reads runtime code.
- One image per connector (`--build-arg CONNECTOR=<id>`). Several connectors in one process is out of scope: it would need per-connector routing, allowlists and credentials.
- The runtime can't depend on any connector class, which keeps the dependency direction one-way (connectors → runtime).

## Sources

- Spring Boot executable jar, `PropertiesLauncher` and `loader.path`: https://docs.spring.io/spring-boot/specification/executable-jar/launching.html
- Spring Boot Maven plugin, repackage `classifier` and `layout`: https://docs.spring.io/spring-boot/maven-plugin/packaging.html
