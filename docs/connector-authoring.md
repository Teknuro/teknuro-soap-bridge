# Writing a connector

A connector turns one client SOAP service into a small REST/JSON API served by the Teknuro SOAP Bridge. It is a
Maven module of **resources and tests only**: no Java production code, and no change to `bridge-runtime`
(ADR-0005, SPEC A15). `connectors/synthetic-person` is the worked example; everything below is checked by the
runtime at startup, and a broken bundle stops the process (SPEC §5.1).

## 1. Module layout

```
connectors/<connector-id>/
├── pom.xml                                   # copy synthetic-person's: runtime (provided), testkit (test)
├── README.md                                 # what the connector is; labels the golden .json files if synthetic
└── src/
    ├── main/resources/connector/<connector-id>/
    │   ├── connector.yaml                    # the manifest (section 2)
    │   ├── openapi.yaml                      # the REST contract (section 3)
    │   ├── wsdl/<service>.wsdl
    │   ├── xsd/<schema>.xsd                  # exactly one XSD; it imports any others
    │   └── xslt/<operation>.request.xsl, <operation>.response.xsl
    └── test/
        ├── java/...                          # golden, contract and E2E tests (section 6)
        └── resources/
            ├── golden/<operation>/<case>/    # request.json, soap-request.xml, soap-response.xml, response.json
            └── wiremock/mappings/*.json      # the compose mock (section 7)
```

`<connector-id>` matches `[a-z0-9][a-z0-9-]*` and is the module directory, the resource directory, the manifest
`id` and the deployment setting `bridge.connector.id`. Add the module to the root `pom.xml` `<modules>`.

## 2. `connector.yaml`

```yaml
id: synthetic-person
version: 1.0.0
synthetic: true                       # shown in /actuator/info; false for a real connector
soap:
  wsdl: wsdl/person-service.wsdl
  xsd: xsd/person.xsd                 # validates outbound and inbound payloads
  service: "{urn:...:v1}PersonService"
  port: "{urn:...:v1}PersonPort"
  soapVersion: "1.1"
  endpointRef: person-service         # a NAME, resolved from deployment config, never a URL
operations:                           # 1 or 2
  - id: get-person
    http: { method: GET, path: "/api/v1/persons/{personId}" }   # quote paths with {…}
    soapOperation: "{urn:...:v1}GetPerson"
    soapAction: "urn:...:v1#GetPerson"
    request:  { xslt: xslt/get-person.request.xsl,  element: "{urn:...:v1}GetPersonRequest" }
    response: { xslt: xslt/get-person.response.xsl, element: "{urn:...:v1}GetPersonResponse" }
    faults:                           # optional
      - match: "{urn:...:v1}PersonNotFound"   # the fault's detail element, exact QName
        status: 404                   # 4xx or 5xx
        type: person-not-found        # problem type suffix: [a-z0-9]+(-[a-z0-9]+)*
    timeouts: { connectMs: 2000, receiveMs: 10000 }   # overall deadline = connect + receive
security:
  wsSecurity: usernameToken           # or none (ADR-0007)
  passwordType: PasswordText
```

The loader refuses unknown fields, paths outside the bundle, a missing file, an XSD or XSLT that doesn't compile,
more than 2 operations, duplicate routes or ids, a route missing from `openapi.yaml`, and invalid `faults:` entries.
A fault that isn't listed (or has no detail) becomes 502 `upstream-fault`; nothing from the fault body is exposed.

## 3. `openapi.yaml`

- OpenAPI **3.1**. Every manifest route must be in `paths` with the same method. Copy the `Problem` schema and the
  `CorrelationId` parameter/header from the example, and list the problem responses (400/404/413/415/500/502/504).
- **Requests are validated against this file** (ADR-0004): path and query parameters (values arrive as strings and
  are retried as numbers/booleans only on a `type` error), and a JSON body. Errors name the field and the rule,
  never the value.
- A request body must be `application/json` only. Use closed objects (`additionalProperties: false`): unknown
  properties are then a 400. Body limits come from the runtime: 256 KiB, depth 32, strings 64 KiB (SPEC §7.2).
- `$ref`s must be local (`#/...`); nothing is fetched remotely and an unresolvable ref fails startup.
- Run `redocly lint` (C5) on it; `scripts/check.sh full` does.

## 4. Mappings (XSLT 3.0, Saxon-HE)

**Request stylesheet** — called by its initial template with one string parameter, `request`, the normalised
request as JSON:

```json
{ "operation": "search-persons", "path": {}, "query": {}, "body": { "familyName": "Example" } }
```

Path and query values are strings; `body` is the parsed JSON body or `null`. Output the SOAP **body payload only**
(the operation's request element, no envelope, no XML declaration):

```xml
<xsl:param name="request" as="xs:string" required="yes"/>
<xsl:template name="xsl:initial-template">
  <xsl:variable name="body" select="json-to-xml($request)/fn:map/fn:map[@key = 'body']"/>
  <p:FindPersonsRequest>
    <p:familyName><xsl:value-of select="$body/fn:string[@key = 'familyName']"/></p:familyName>
  </p:FindPersonsRequest>
</xsl:template>
```

**Response stylesheet** — the context item is the validated response payload element; produce the JSON body
with `xml-to-json()` (`<xsl:output method="text"/>`, a `match="/p:...Response"` template).

The output of the request stylesheet and the upstream response are both validated against the XSD; an invalid
request payload is a connector bug and returns 500 `mapping-error` without calling the service. Stylesheets run
locked down (ADR-0003): no `doc()`/`unparsed-text()`/`collection()` or remote `xsl:import`, no `xsl:evaluate`, no
`xsl:result-document` and no environment access.

## 5. Goldens

One directory per operation and outcome: at least `found` plus a fault/empty case (C4 `GoldenTest`: 2 per
operation). Each holds `request.json` (mapping input), `soap-request.xml` and `soap-response.xml` (payloads, with
the synthetic label comment if applicable) and `response.json` (the REST body, or the expected problem body
without `correlationId` for a mapped fault).

- XML is compared after C14N, JSON structurally. Every golden SOAP payload must validate against the XSD (C7,
  `xmllint`).
- `-Dgolden.update=true` rewrites goldens locally to review a diff; it is refused when `CI` is set. **Changing or
  deleting** an existing golden needs a mapping change (`.xsl`/`.xsd`/`.wsdl`/`connector.yaml`) in the same
  connector (CONSTRAINTS floor); adding a new golden doesn't.

## 6. Tests to write

Name classes by suffix; `scripts/RequiredTests.java` counts them (CONSTRAINTS C4):

| Suffix | What | Example |
|---|---|---|
| `GoldenTest` | each mapping vs its goldens, plus XSD validation | `SyntheticPersonGoldenTest` |
| `RestContractIT` | every produced body validates against `openapi.yaml` (200 and problems) | `SyntheticPersonRestContractIT` |
| `SoapContractIT` | outbound payloads and mock responses vs the XSD, WSDL boots in CXF | `SyntheticPersonSoapContractIT` |
| `FaultMappingIT` | mapped fault → configured status, unmapped → 502, no fault text exposed | `SyntheticPersonFaultMappingIT` |
| `UpstreamFailureIT` | timeout, refused, reset, empty response; one request, no retry | `SyntheticPersonUpstreamFailureIT` |
| `LogCanaryIT` | canaries absent from all output on 5 paths | `SyntheticPersonLogCanaryIT` |
| `E2EIT` | REST → SOAP → REST against WireMock | `SyntheticPersonE2EIT` |

Copy the example's tests and adapt the routes, payloads and goldens. ITs use WireMock on localhost only; never a
real SOAP endpoint or credentials (SPEC §7.8). Then run `scripts/check.sh task`.

## 7. Local stack and image

- `src/test/resources/wiremock/mappings/*.json` answer `POST` with the golden response payloads in a SOAP envelope,
  matched on `SOAPAction`; a test asserts they equal the goldens (`SyntheticPersonMockMappingTest`).
- Build the image with `docker build --build-arg CONNECTOR=<connector-id> -t <tag> .` The connector jar becomes its
  own layer in `/app/connectors/`.

## 8. Deployment config (not in the bundle)

| Setting | Meaning |
|---|---|
| `bridge.connector.id` | which bundle to load |
| `bridge.endpoints.<endpointRef>.url` | the SOAP endpoint (https; http only for localhost/host.docker.internal under the `local`/`test` profile) |
| `bridge.outbound.allowed-endpoints[n]` | must contain that exact URL, or startup fails (SPEC §7.3) |
| `bridge.ws-security.username`, `.password` | UsernameToken credentials (environment or secret file) |
| `bridge.tls.truststore.*`, `bridge.tls.keystore.*` | optional TLS trust and mTLS client key (SPEC §7.4) |

## 9. Synthetic data

A connector built from invented data is labelled **SYNTHETIC EXAMPLE – not derived from any real system** in
every file that can carry a comment (YAML, XML, XSLT, Java), in the OpenAPI `info`, and in the module README for
the `.json` goldens; WireMock mappings carry it in `metadata.label`. Use `example.invalid` addresses. Set
`synthetic: false` only for a real connector, which also needs real (approved) contract files.
