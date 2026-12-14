# ADR-0001: Java 25, Spring Boot 4.2, CXF 4.2.5, Saxon-HE 13.1, Maven

- **Status:** Accepted (stack chosen by the user 2026-12-11; confirmed at Checkpoint A 2026-12-14)
- **Evidence:** `CxfBootSpikeIT` (T1), plus the T2–T4 spike tests that run on the same classpath

## Context

The bridge needs a long-supported JVM, a web framework with Actuator, OpenTelemetry and structured logging, a SOAP client with WS-Security, and an XSLT 3.0 processor. CXF's documentation said the 4.2 line targets Spring 7 and Jakarta EE 11, but nothing said it was tested on Spring Boot 4.2: the CXF 4.2.5 parent POM builds against Boot 4.1.3. That was the main stack risk (SPEC §14).

## Decision

| Component | Version |
|---|---|
| Java | 25 LTS (Temurin 25.0.5.1+2) |
| Spring Boot | 4.2.0 (Spring Framework 7.1.0, Jackson 3.1.8, Tomcat 11.0.27) |
| Apache CXF | 4.2.5: `cxf-rt-frontend-jaxws`, `cxf-rt-transports-http`, `cxf-rt-ws-security` (client only, no CXF servlet or starter) |
| WSS4J | 4.0.3, managed by CXF |
| Saxon | Saxon-HE 13.1 (MPL 2.0), see ADR-0003 |
| Build | Maven 3.9.16 via Maven Wrapper 3.3.4 (only-script, `distributionSha256Sum` pinned) |

**OpenSAML is excluded** from `cxf-rt-ws-security` (`org.opensaml:*`). The pilot profile is UsernameToken only (ADR-0007), which needs no SAML. The exclusion removes 23 jars (OpenSAML 5.2.3, Shibboleth 9.2.3, and the httpclient5/httpcore5 that only Shibboleth pulled in), so Trivy (C15, C16) has less to scan. `CxfBootSpikeIT.openSamlIsNotOnTheClasspath` keeps it excluded. `DispatchWss4jSpikeIT` still puts a UsernameToken on the wire without it.

Fallback considered and not needed: dropping to Boot 4.1.x, the version CXF builds against.

## Consequences

- T1 shows the stack is consistent at runtime: CXF 4.2.5 is the `jakarta.xml.ws` provider, one Spring version, and all Jakarta APIs on EE 11 (xml.ws 4.0.3, xml.bind 4.0.5, xml.soap 3.0.2). The only `javax.*` artifact is `javax.cache:cache-api`, which WSS4J uses for its replay cache.
- `saaj-impl` 3.0.6 arrives transitively, so no extra SAAJ dependency is needed.
- **Compatibility rule:** CXF 4.2.x requires Boot 4.x. A Boot or CXF bump must keep `CxfBootSpikeIT` green; it asserts the major/minor versions.
- **Adding SAML later** (a new WS-Security mechanism, which SPEC §13 says to ask first about) means removing the exclusion and that test.
- The Mockito/Byte Buddy dynamic-agent warning from the test starter is harmless today; revisit if Mockito is used.

## Sources

- Spring Boot system requirements: https://docs.spring.io/spring-boot/system-requirements.html
- CXF downloads and release lines: https://cxf.apache.org/download.html
- CXF WS-Security: https://cxf.apache.org/docs/ws-security.html
- Apache WSS4J: https://ws.apache.org/wss4j/
- Temurin support roadmap: https://adoptium.net/support/
- JDK 25: https://openjdk.org/projects/jdk/25/
