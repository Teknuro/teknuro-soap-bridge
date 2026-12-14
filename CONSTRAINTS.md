# Constraints

Last reviewed: 2026-12-11. Status: **Approved 2026-12-11**. Stack: Java 25, Maven, Spring Boot 4.2 (see SPEC.md §3).

This file is the bar for "good enough to merge". **It is never weakened to make a change pass.** Loosening a rule needs its own commit, a reason, and the owner's approval. Tightening can happen anytime.

Every check blocks (decided 2026-12-11). There are no warn-only gates.

Current phase: slice

Phases run in order `slice` → `mvp`. The phase decides which C4 test categories are due (see the C4 table). Moving the phase forward only tightens the bar. Moving it back is a loosening, and FloorGuard flags it.

---

## Floor (always enforced)

These hold from the first commit and need no numbers:

- **No skipped or disabled tests:**
  - no `@Disabled` or `@DisabledIf*`
  - no `Assumptions.assume*` that can skip in CI
  - no `-DskipTests`, `-Dmaven.test.skip`, `-DskipITs` or `testFailureIgnore`
  - no `<skip>true</skip>` on surefire, failsafe, enforcer or any scan
- **No deleted tests and no removed assertions** in a test that stays. One exception, for an intended contract change: an assertion line may be replaced by one in the same file that is identical except for the arguments of its final matcher call (same subject, same matcher, e.g. `containsExactly("a")` → `containsExactly("a", "b")`). Weakening the matcher or deleting the line is still a violation.
- **No silenced checks:**
  - no `|| true`, `continue-on-error`, `--exit-code 0` or lowered `--severity`
  - no new `.trivyignore` / `.gitleaksignore` entries and no `gitleaks:allow` without a row in Exceptions
  - no `-Dgolden.update=true` outside a local run
- **No unfinished work:**
  - no `throw new UnsupportedOperationException("not implemented")` or empty `catch {}` in `src/main`
  - no `TODO` standing in for an implementation
- **No secrets** in the repo, the image, logs or test fixtures.
- **No payload logging by default.** No CXF logging feature or interceptors, and no body/envelope/header values in log statements.
- **Existing golden files change only with a mapping change.** A diff that modifies or deletes a file under `golden/**` must also touch an `.xsl`, `.xsd`, `.wsdl` or `connector.yaml` in the same connector. Adding a new golden file is allowed on its own: it adds an expectation and can't rewrite one to match.
- **This file is not loosened** in the same change as the code that was failing it.

Checked by `java scripts/FloorGuard.java --base origin/main` (diff-scoped; exit 0 clean, 1 violation, 2 could not run). This is a Java single-file adaptation of the agent-skills floor-guard reference, so the project needs no second runtime.

---

## Enforced

| # | Rule | Checked by | Runs at | Why |
|---|------|-----------|---------|-----|
| C1 | **Clean build**: fresh clone → compile, all tests, package; exit 0 | `./mvnw -B -ntp clean verify` | task end, CI | The only build that counts is one with no leftover `target/` state |
| C2 | **Toolchain pinned**: Java `[25,26)`, Maven ≥ 3.9 | `maven-enforcer-plugin` `requireJavaVersion`, `requireMavenVersion` (bound to `validate`) | every build | CXF 4.2 needs Maven 3.9+, and SPEC pins Java 25 LTS |
| C3 | **Zero failing and zero skipped tests** across Surefire (`*Test`) and Failsafe (`*IT`) | `java scripts/RequiredTests.java` reads `**/target/{surefire,failsafe}-reports/TEST-*.xml`; fails if any `failures`, `errors` or `skipped` > 0 | task end, CI | A skipped test is a disabled check. Counting skips catches `@Disabled` and assumption-based skips. |
| C4 | **Required test categories exist and ran.** Every category due in the current phase meets its minimum of executed test cases per class-name suffix (table below). | same script | task end, CI | Stops a whole category quietly disappearing. The minimums come from SPEC §9. |
| C5 | **REST contract (external)**: each connector's `openapi.yaml` lints clean | `docker run --rm -v "$PWD:/spec" redocly/cli:<pinned> lint /spec/connectors/*/src/main/resources/connector/*/openapi.yaml` | CI | An outside linter, not our own tests, judges the contract |
| C6 | **REST contract (suite)**: every response body produced in `*RestContractIT` validates against `openapi.yaml` | `./mvnw -B verify` (C4 category `RestContractIT`) | task end, CI | Runtime output must match the published contract (SPEC A3) |
| C7 | **SOAP contract (external)**: every golden SOAP payload validates against the connector XSD | `xmllint --noout --nonet --schema <connector>/xsd/*.xsd <connector>/golden/**/soap-*.xml` | CI | libxml2 is an independent validator, separate from our JAXP setup (SPEC A4) |
| C8 | **SOAP contract (suite)**: WSDL loads in CXF; outbound requests and mock responses validate against the XSD in `*SoapContractIT` | `./mvnw -B verify` (C4) | task end, CI | SPEC A4 |
| C9 | **XML hardening is centralised**: no XML/XSLT factory created outside `com.teknuro.bridge.xml` | `git grep -nE '(DocumentBuilderFactory\|SAXParserFactory\|XMLInputFactory\|TransformerFactory\|SchemaFactory)\.new(Default)?(Instance\|Factory)\|new Processor\(' -- '*/src/main/java' ':!*/com/teknuro/bridge/xml/*'` returns nothing | every edit (in FloorGuard), CI | One hardened factory (SPEC §7.1). A stray factory bypasses every XXE test. |
| C10 | **XML attack corpus rejected** (XXE file and http, parameter entity, billion laughs, quadratic blowup, DOCTYPE, depth, oversized, XInclude) | `./mvnw -B verify` (C4 category `XmlSecurityTest`/`XmlSecurityIT`) | task end, CI | SPEC A7. Library defaults are not documented, so tests prove the behaviour. |
| C11 | **No payload-logging dependency**: `org.apache.cxf:cxf-rt-features-logging` is banned | `maven-enforcer-plugin` `bannedDependencies` | every build | Payload logging is impossible if the feature isn't on the classpath |
| C12 | **No payloads in logs**: canary value absent from all log output on 5 paths (success, fault, timeout, invalid request, invalid response) | `./mvnw -B verify` (C4 category `LogCanaryIT`) | task end, CI | SPEC A11. Proven at runtime, not only by code review. |
| C13 | **No secrets in the working tree or staged changes** | `gitleaks git --staged --redact --no-banner` | pre-commit | Cheapest point to stop a leak. `--redact` keeps the value out of agent transcripts. |
| C14 | **No secrets in history** | `gitleaks git --redact --no-banner` | CI | Catches anything committed with `--no-verify` |
| C15 | **Dependencies and config**: nothing HIGH or CRITICAL | `trivy fs --scanners vuln,misconfig --severity HIGH,CRITICAL --exit-code 1 .` | CI | Below HIGH is mostly noise for an MVP. `misconfig` catches Dockerfile issues such as running as root. |
| C16 | **Container image**: nothing HIGH or CRITICAL with an available fix, and no secrets baked in | `docker build --build-arg CONNECTOR=synthetic-person -t teknuro-soap-bridge:ci .` then `trivy image --scanners vuln,secret --severity HIGH,CRITICAL --ignore-unfixed --exit-code 1 teknuro-soap-bridge:ci` | CI | `--ignore-unfixed` because nothing can be done about an unfixed base-image CVE except an exception that expires. Fixed ones must be picked up. |
| C17 | **Container smoke**: image starts as non-root, readiness UP, one GET against the mock returns 200 | `scripts/smoke.sh` (compose + curl) | CI | SPEC A13. The image itself must work, not just the jar. |
| C18 | **Floor guard** passes | `java scripts/FloorGuard.java --base origin/main` | every edit, CI | Enforces the Floor section above |

### C4 minimum test counts

The script counts executed (non-skipped) test cases whose class name ends in each suffix. Parameterised cases count individually.

| Suffix | Required from | Min (slice) | Min (mvp) | Source |
|--------|---------------|-------------|-----------|--------|
| `GoldenTest` | slice | 2 per operation (found request, found response) | 2 per operation (found, fault) | SPEC A2 |
| `RestContractIT` | slice | 1 | 1 | SPEC A3 |
| `SoapContractIT` | slice | 1 | 1 | SPEC A4 |
| `FaultMappingIT` | mvp | — | 2 (mapped, unmapped) | SPEC A5 |
| `UpstreamFailureIT` | mvp | — | 4 (timeout, refused, reset, empty response) | SPEC A6 |
| `XmlSecurityTest` + `XmlSecurityIT` | slice | 9 (one per attack in C10) | 9 (one per attack in C10) | SPEC A7 |
| `LogCanaryIT` | slice | 1 (success path) | 5 (paths in C12) | SPEC A11 |
| `E2EIT` | slice | 1 | 1 | SPEC §9.1 |

`scripts/RequiredTests.java` reads this table and the `Current phase:` line directly, so this file stays the only source of the numbers. A category is due when its `Required from` phase is at or before the current phase. Its minimum is the value in the current phase's column, and `—` means not due. The current phase is the *target*: until its checkpoint is reached, C4 reports which due categories are still missing.

Unit tests (`*Test` without one of these suffixes) have no minimum. TDD sets their number.

---

## Measured, not yet enforced

| Metric | Today | Direction | Tool |
|--------|-------|-----------|------|
| Line coverage, `bridge-runtime` | — (no code yet) | recorded after the first vertical slice, then must not fall by more than 0.5 pt | JaCoCo `report` from the existing `verify` run (no second test run) |
| `./mvnw -B verify` wall time | — | recorded after the slice; must stay under the C-stage budget below | CI timing |

Coverage was not asked for as a gate. It is held as a ratchet so it can't quietly decay.

---

## Where each check runs

| Stage | Command | Contains | Budget | Why this budget |
|-------|---------|----------|--------|-----------------|
| **fast** (edit loop) | `scripts/check.sh fast` | `./mvnw -q -o -pl <changed modules> -am compile`, C9, C13, C18 | ≤ 20 s | javac on one module plus two greps. Any slower and it gets skipped. |
| **task** (before handing back) | `scripts/check.sh task` | fast + C1, C3, C4, C6, C8, C10, C11, C12 (Maven `verify` on the whole repo) | ≤ 3 min | The repo is small, so a full `verify` beats diff-scoping logic. Re-measure after the slice. |
| **full** (CI, every PR) | `scripts/check.sh full` | task + C5, C7, C14, C15, C16, C17 | ≤ 15 min | Needs Docker and network (Trivy DB, image build) |

`scripts/check.sh` is a convenience wrapper. **This file is canonical**: if the script and this table disagree, this table wins.

External checks, judged outside our own test suite: Trivy (vulnerability DB), gitleaks (rule set), xmllint (XSD), Redocly (OpenAPI). Tool versions are pinned in `scripts/check.sh` and in CI. CI actions are pinned by commit SHA.

---

## Exceptions

Allowed only for **C15/C16 findings** with no fix available or a documented non-reachable path, never for Floor items. Each needs a matching `.trivyignore` line with `exp:<date>`. Maximum lifetime is 90 days: long enough to wait for an upstream fix, short enough to be re-checked. IDs are `E1`, `E2`, …; FloorGuard flags every new row.

| ID | Rule | Finding | Reason | Owner | Expires |
|----|------|---------|--------|-------|---------|
| — | — | — | — | — | — |

---

## Not covered (deliberately)

- **Accessibility and web performance:** there is no UI and no page URL, so the dimension is dropped.
- **Code style / lint gate:** not requested. Spotless is only proposed in SPEC §12, pending approval.
- **Semgrep / SAST:** not requested. C9 plus the XML attack corpus cover the main risk (XXE). Add Semgrep `p/java` if the codebase grows beyond the MVP.
- **Mutation testing:** too heavy for the MVP.
