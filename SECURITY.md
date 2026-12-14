# Security policy

The Teknuro SOAP Bridge sits between REST clients and SOAP services that may carry personal data and credentials,
so we take reports seriously.

## Supported versions

| Version | Supported |
|---|---|
| 0.1.x | Yes |
| < 0.1 | No |

Only the latest release line receives security fixes while the project is at 0.x.

## Reporting a vulnerability

Please **do not** open a public issue, pull request or discussion for a security problem.

Report it privately through GitHub: open the repository's **Security** tab and choose **Report a vulnerability**
(GitHub private vulnerability reporting). If that option isn't available to you, contact Teknuro through
[https://www.teknuro.com](https://www.teknuro.com) and ask for a security contact; don't include vulnerability
details in that first message.

Include, where you can:

- the affected version or commit;
- a description of the issue and its impact;
- steps or a minimal configuration to reproduce it (synthetic data only, please);
- any suggested fix.

We aim to acknowledge a report within 5 working days and to agree on a disclosure timeline with you. We will
credit reporters in the release notes unless you prefer otherwise.

## Scope

In scope: the runtime (`bridge-runtime`), the test kit, the example connector, the Dockerfile, the compose file and
the build scripts in this repository.

Out of scope: vulnerabilities in third-party dependencies that have no impact on the bridge (report those
upstream), deployments that disable the documented safeguards, and issues that need access to the management port
or the deployment configuration.

## Hardening already in place

See SPEC.md §7 and ADR-0006/0007/0009: hardened XML parsing, XSLT lockdown, outbound endpoint allowlist, no
redirects, TLS with mandatory hostname verification, input limits, no payload logging, a non-root container
image, and automated secret and vulnerability scans in CI (`scripts/check.sh full`).
