# synthetic-person connector

> **SYNTHETIC EXAMPLE – not derived from any real system.**
> This connector exists to build and test the bridge. It proves nothing about compatibility with any real SOAP service (SPEC §13).

Two operations (document/literal, SOAP 1.1):
- `get-person`: `GET /api/v1/persons/{personId}` → SOAP `GetPerson`
- `search-persons`: `POST /api/v1/persons/search` (JSON body) → SOAP `FindPersons`

| File | What it is |
|---|---|
| `src/main/resources/connector/synthetic-person/connector.yaml` | Manifest (SPEC §5.1) |
| `.../openapi.yaml` | REST contract, OpenAPI 3.1 (SPEC §5.2) |
| `.../wsdl/person-service.wsdl`, `.../xsd/person.xsd` | SOAP contract (SPEC §5.4) |
| `src/test/resources/golden/get-person/<case>/` | Golden SOAP body payloads: `found`, `not-found` (fault detail) |
| `src/test/resources/golden/search-persons/<case>/` | Goldens for `POST /api/v1/persons/search` → `FindPersons`: `found`, `empty` |

All personal data in this module is invented and uses `example.invalid` addresses.

The golden `.json` files can't carry a comment, so this README is their synthetic label: everything under `src/test/resources/golden/` is a SYNTHETIC EXAMPLE – not derived from any real system.
