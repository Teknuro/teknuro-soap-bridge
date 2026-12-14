# ADR-0007: WS-Security limited to outbound UsernameToken via WSS4J

- **Status:** Accepted (decided by the user at spec time; implemented in T9)
- **Evidence:** `SyntheticPersonSoapContractIT` (UsernameToken sent, password never in logs or `toString`), `SyntheticPersonLogCanaryIT` (no `UsernameToken`, `wsse:` or password in any output), `CxfBootSpikeIT.openSamlIsNotOnTheClasspath`

## Context

The pilot SOAP services authenticate callers with a WS-Security UsernameToken. The full WS-Security stack (signatures, encryption, SAML, SecureConversation) is large, hard to configure safely and pulls in OpenSAML and its transitive dependencies. None of it is needed for the pilot profile, and every extra mechanism is attack surface.

## Decision

- **Outbound only:** `WSS4JOutInterceptor` with action `UsernameToken Timestamp`, `PasswordText` (over TLS, ADR-0009/§7.4). Enabled per connector with `security.wsSecurity: usernameToken` in `connector.yaml`; `none` sends no security header.
- **Credentials from deployment config only:** `bridge.ws-security.username` and `.password` (environment or mounted secret), never in the bundle or the image. `WsSecurityCredentials.toString()` masks the password; the password reaches WSS4J through a callback, not a property value.
- **No inbound security processing** on responses.
- **OpenSAML excluded** from `cxf-rt-ws-security` (ADR-0001); a test proves it's absent.
- Any other mechanism (PasswordDigest, signatures, encryption, SAML) is an "ask first" change (SPEC §13) and gets its own ADR.

## Consequences

- PasswordText relies on TLS to the upstream (T19); `PasswordDigest` and whether to keep the `Timestamp` are revisited when the pilot WSDL arrives (SPEC §15 #1, #2).
- The dependency tree stays small: no OpenSAML, no XML signature/encryption configuration to get wrong.
- A connector needing more than UsernameToken can't be onboarded without a design change, which is intended.

## Sources

- Apache CXF WS-Security (WSS4J interceptors): https://cxf.apache.org/docs/ws-security.html
- Apache WSS4J configuration (`action`, `passwordType`): https://ws.apache.org/wss4j/config.html
- OASIS Web Services Security UsernameToken Profile 1.1.1: https://docs.oasis-open.org/wss-m/wss/v1.1.1/wss-UsernameTokenProfile-v1.1.1.html
