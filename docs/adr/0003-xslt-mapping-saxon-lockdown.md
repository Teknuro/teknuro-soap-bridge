# ADR-0003: XSLT 3.0 mappings on Saxon-HE 13.1, with a five-setting lockdown

- **Status:** Accepted (Checkpoint A, 2026-12-14)
- **Evidence:** `SaxonSpikeTest` (T4)

## Context

Each connector maps REST JSON to a SOAP payload and the SOAP response back to JSON. XSLT 3.0 can do both with `json-to-xml()` and `xml-to-json()`, so the mapping is data in the connector bundle, not Java code. Saxon's feature matrix puts XSLT 3.0 and XPath 3.1 JSON support in HE, but doesn't name these two functions. A stylesheet is also code: unless Saxon is locked down, it can read files and URLs, evaluate dynamic XPath, write files and read environment variables.

## Decision

- Mappings are XSLT 3.0 stylesheets from the connector bundle on the classpath. The request JSON goes in as a string parameter and goes through `json-to-xml()`. The response comes back as XML wrapped from a DOM that `SecureXml` already parsed, and goes out through `xml-to-json()`.
- **One locked-down `Processor` per bundle.** It compiles the stylesheets and wraps the input. Saxon rejects nodes from a different Processor ("wrong Configuration").
- **Compile from a stream we open:** `new StreamSource(url.openStream(), url.toExternalForm())`. Given only a system ID, Saxon fetches the stylesheet itself, through the resolver we just locked.
- **Lockdown, all five settings** (`SecureXml`, T5):

| Setting | What it stops |
|---|---|
| `Feature.ALLOW_EXTERNAL_FUNCTIONS = false` | `xsl:result-document` writing files; also hides environment variables |
| `Feature.DISABLE_XSL_EVALUATE = true` | `xsl:evaluate` (the only setting that does) |
| `Feature.ALLOWED_PROTOCOLS = ""` | `doc`, `unparsed-text`, `collection`, `xsl:import` over file and http |
| Deny-all `ResourceResolver` on the `Configuration` | the same, independently |
| Empty `Feature.ENVIRONMENT_VARIABLE_RESOLVER` | `environment-variable()`, `available-environment-variables()` |

## Consequences

- No Saxon PE/EE licence is needed. Streaming and schema-awareness (EE only) aren't used.
- The lockdown was mutation-checked one setting at a time, then in pairs. It forms two pairs of independent layers: protocols and resolver for resource access, and external functions and the environment resolver for environment variables. `DISABLE_XSL_EVALUATE` stands alone. Removing any single setting therefore weakens defence in depth even where a test still passes, so all five stay.
- During T4, two tests (`doc` and `collection` on `/etc`) passed even with no lockdown, because the targets aren't XML. They now use well-formed XML in a temp directory. T5's attack cases must likewise fail when the lockdown is removed.
- Saxon 13.1 has no `Configuration` setter for the environment resolver; use the `Feature`.
- Saxon never parses untrusted input: it only sees DOMs from `SecureXml` (ADR-0006).

## Sources

- Saxon 13 feature matrix (HE/PE/EE): https://www.saxonica.com/html/products/feature-matrix-13.html
- Saxon 13 documentation, configuration features: https://www.saxonica.com/documentation13/index.html
- XPath and XQuery Functions 3.1, `json-to-xml` / `xml-to-json`: https://www.w3.org/TR/xpath-functions-31/
- XSLT 3.0: https://www.w3.org/TR/xslt-30/
