# ADR-0006: One hardened XML factory for every parse

- **Status:** Accepted (T5, enforced since; was "Proposed" in SPEC §4.3)
- **Evidence:** `XmlSecurityTest` (24 cases, C4 min 9), `SyntheticPersonSoapContractIT` (StAX depth limit through CXF), the C9 check in `scripts/FloorGuard.java`

## Context

The bridge parses untrusted XML (upstream SOAP responses) and trusted-but-reviewed XML (bundle XSD, WSDL, XSLT). JAXP, StAX, CXF and Saxon each have their own defaults for DTDs, external entities, XInclude and size limits, and several of those defaults aren't documented (SPEC §3, §14). Hardening each call site separately means one forgotten factory reopens XXE or billion-laughs.

## Decision

- **`com.teknuro.bridge.xml.SecureXml` is the only place that creates XML or XSLT factories** (SPEC §7.1):
  - `parse`: DOCTYPE rejected, external entities off, XInclude off, secure processing on, element depth 64, input capped at 5 MiB, a silent error handler, and a fixed-message `XmlRejectedException` with no cause.
  - `schema`: XSD compiled with a resolver that only serves files inside the connector bundle (no `..`, no remote).
  - `newProcessor`: Saxon with the five lockdown settings of ADR-0003.
  - `applyStaxLimits`: the CXF bus StAX limits (depth 64, 10 000 children, 100 attributes, 1 MiB text, 5 MiB characters).
- Payloads are validated with `SecureXml` in both directions, not by CXF's schema validation, whose errors quote payload values (ADR-0002 amendment).
- **Enforced mechanically (C9):** FloorGuard fails any `*Factory.new(Default)?(Instance|Factory)` or `new Processor(` in `src/main/java` outside `com.teknuro.bridge.xml`.
- The attack corpus lives in the testkit (`XmlAttack`, `xml-attacks/*.xml`): XXE file and http, parameter-entity XXE, billion laughs, quadratic blowup, DOCTYPE, depth, oversized input, XInclude.

## Consequences

- A new XML need means extending `SecureXml`, which forces the hardening review.
- Each attack is proven against `SecureXml` itself (`XmlSecurityTest`). Through the upstream path, the depth limit is proven end to end (T9); the other attacks reach `SecureXml` because every response is parsed by it, but there is no separate per-attack upstream test (`XmlSecurityIT`, not planned unless asked; see the A1–A15 map).
- Library defaults are never relied on: the tests prove the behaviour, so a dependency upgrade that changes a default fails a test.

## Sources

- OWASP XML External Entity Prevention Cheat Sheet: https://cheatsheetseries.owasp.org/cheatsheets/XML_External_Entity_Prevention_Cheat_Sheet.html
- JAXP security (`ACCESS_EXTERNAL_*`, `FEATURE_SECURE_PROCESSING`, `jdk.xml.maxElementDepth`): https://docs.oracle.com/en/java/javase/25/security/java-api-xml-processing-jaxp-security-guide.html
- Apache CXF security advisories and StAX limits (`org.apache.cxf.stax.*`): https://cxf.apache.org/docs/security.html
