# ADR-0009: Default `java.net.http` conduit, mapped on the first cause, with one overall deadline per call

- **Status:** Accepted (Checkpoint A, 2026-12-14)
- **Evidence:** `ConduitTimeoutSpikeIT` (T3). The deadline is proven in T9.

## Context

CXF 4.x defaults to `HttpClientHTTPConduit` (`java.net.http`). CXF's documentation describes that client as resource-hungry and offers `force.urlconnection.http.conduit=true` to revert to URLConnection. SPEC §14 recorded a reported gap in how the `java.net.http` conduit enforces ReceiveTimeout. SPEC §12 also needed to know which exception types arrive for each transport failure.

## Decision

1. **Keep the default conduit.** Don't set `force.urlconnection.http.conduit`.
2. **Map transport failures on `WebServiceException.getCause()`, not the root cause.** Check the timeout first, then `ConnectException`, then any other `IOException` (both of the first two are `IOException`s).
3. **One overall deadline per call** (open question 5, option a). `SoapInvoker` runs `dispatch.invokeAsync(...)` and waits with `Future.get(connectMs + receiveMs)`. When the wait runs out, it cancels the call and returns 504 `upstream-timeout`. No new setting: the defaults give 12 s.

## Consequences

- **No chunked requests (T24):** with the `java.net.http` conduit, a SOAP request above CXF's 4096-byte chunking threshold failed with `EOFException: EOF reached while reading` (502), found in the MVP review; payloads up to ~3 KB worked. `HTTPClientPolicy.setAllowChunking(false)` sends a `Content-Length` instead and fixes it with every timeout, failure, TLS and redirect test green. The URLConnection conduit (`force.urlconnection.http.conduit`) also fixed it but broke four existing tests (receive-timeout bound, reset and empty-response mapping), confirming decision 1. Requests are bounded (256 KiB JSON, XSD-valid payload), so buffering them is cheap. Whether the root cause is the conduit or WireMock's Jetty wasn't isolated; not chunking avoids it either way. Covered by `RequestBodyIT.soapPayloadOver4KiBReachesTheUpstreamWhole` (5 000 and 60 000 characters).
- **TLS on this conduit (T19):** `TLSClientParameters.secureSocketProtocol` is passed on as the *only* allowed `SSLParameters` protocol, and `"TLS"` is refused (`Unsupported protocol: TLS`, surfacing as 502). The bridge leaves it unset, so the JDK default applies: TLS 1.3 and 1.2, with 1.0/1.1 disabled. Hostname verification is the JDK's endpoint identification; `disableCNCheck` is never set (mutation-checked in `SyntheticPersonTlsIT`).
- **The reported gap does not reproduce** on CXF 4.2.5 with JDK 25.0.5.1. Late headers and a stall after headers both fail in 1.0 s with ReceiveTimeout 1 s (URLConnection: 1.3 s).
- **ReceiveTimeout is a read-inactivity timeout,** on both conduits. A body trickling in chunks under 1 s apart ran 2.5 s with ReceiveTimeout 1 s and succeeded. Decision 3 closes that gap; without it, SPEC A6 only holds for a silent upstream.
- Exception types (T3), identical on both conduits at the first cause:

  | Failure | First cause | Root cause (java.net.http) | Bridge error |
  |---|---|---|---|
  | late headers, stalled body | `HttpTimeoutException` | same | 504 |
  | connection refused | `ConnectException` | `ClosedChannelException` | 502 |
  | connection reset | `IOException` | `SocketException` | 502 |
  | empty response | `IOException` | `EOFException` | 502 |

  The root cause differs per conduit and isn't a stable contract; the first cause is.
- With the property set, `HttpClientHTTPConduit` delegates to URLConnection internally. The conduit class name stays the same, but the exceptions change. Any future switch must re-run `ConduitTimeoutSpikeIT`.
- Redirects (302) aren't followed by default, which SPEC §7.3 requires.
- **Not tested:** connect *timeout*, as opposed to refused. It needs a non-routable address, which localhost and CI don't reliably provide.
- **T9 must prove** that cancelling the `Future` releases the connection, as well as returning 504. If it doesn't, T9 reports that before choosing another mechanism.

## Sources

- CXF client HTTP transport (`HttpClientHTTPConduit`, `force.urlconnection.http.conduit`, `HTTPClientPolicy` timeouts): https://cxf.apache.org/docs/client-http-transport-including-ssl-support.html
- CXF JAX-WS Dispatch API (`invokeAsync`): https://cxf.apache.org/docs/jax-ws-dispatch-api.html
