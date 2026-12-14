# Contributing

Thanks for helping improve the Teknuro SOAP Bridge. This file explains how to set up, what every change must pass,
and how to send it.

## Before you start

- For anything beyond a small fix, open an issue first so the approach can be agreed before you write code.
- Read [SPEC.md](SPEC.md) (what the bridge must do) and [CONSTRAINTS.md](CONSTRAINTS.md) (the bar every change
  must meet). Design decisions live in [docs/adr](docs/adr); a change that alters one needs an ADR update.
- Security issues go through [SECURITY.md](SECURITY.md), not public issues.

## Development setup

- JDK 25 and Docker. The Maven Wrapper (`./mvnw`) is included.
- Set `JAVA_HOME`, or put the path of a JDK 25 in a local `.java-home` file (gitignored) for `scripts/check.sh`.
- `scripts/check.sh full` also needs `gitleaks` 8.30.1, `trivy` 0.77.0 and `xmllint`.

```sh
./mvnw -B clean verify      # all tests
scripts/check.sh fast       # while editing: compile changed modules, floor guard, staged secret scan
scripts/check.sh task       # before every commit or pull request
scripts/check.sh full       # what CI runs: adds lint, XSD, history secret scan, Trivy, image build, smoke test
```

## Rules every change follows

- **Tests first.** New behaviour comes with a test that fails without it; bug fixes come with a reproducing test.
  Integration tests use WireMock on localhost. Never point a test at a real SOAP endpoint or use real credentials.
- **The floor in CONSTRAINTS.md is never lowered to make a change pass.** No skipped or disabled tests, no removed
  assertions, no silenced checks, no secrets, no payload logging. `scripts/FloorGuard.java` checks the diff.
  Loosening a rule needs its own pull request with a reason.
- **No payloads, path values, header values (other than the correlation ID) or credentials in logs, errors or
  telemetry.** The log-canary tests enforce this.
- **XML goes through `SecureXml`** only (ADR-0006). No new XML or XSLT factories elsewhere.
- **New dependencies or plugins, raised limits, new WS-Security mechanisms, base-image changes and CI changes**
  are discussed in an issue first (SPEC §13).
- **Synthetic data only.** Example connectors and fixtures use invented data, labelled
  `SYNTHETIC EXAMPLE – not derived from any real system`, with `example.invalid` addresses. Never commit real
  WSDLs, customer data or anything under `examples/pilot/`.
- Keep changes small and focused, and match the existing style.

## Commits and pull requests

- Use [Conventional Commits](https://www.conventionalcommits.org/): `feat:`, `fix:`, `test:`, `docs:`, `refactor:`,
  `build:`, `ci:`, `chore:`. Explain *why* in the body when it isn't obvious.
- One logical change per pull request, with its tests and documentation, and `scripts/check.sh task` passing.
  CI runs `scripts/check.sh full` on every pull request.
- Update [CHANGELOG.md](CHANGELOG.md) under *Unreleased* for user-visible changes.

## Licence of contributions

The project is licensed under the [EUPL-1.2](LICENSE). By submitting a contribution you confirm that you have the
right to do so and agree that it is licensed under the EUPL-1.2, the same licence as the project.
