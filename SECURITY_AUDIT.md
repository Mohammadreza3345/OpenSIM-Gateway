# Security audit

Scope: the whole repository at this commit — the embedded gateway, the Android
app, the Room schema and the scripts. Reviewed by reading the code and by
running the test suite (`gradle testDebugUnitTest`, 94 tests, 0 failures), which
now includes socket-level and webhook-level integration tests.

Severity: **Critical** (remote compromise without credentials) · **High**
(credential or data loss with realistic preconditions) · **Medium** (needs
local access or a misconfiguration) · **Low** (defence in depth).

---

## Findings

| ID | Finding | Severity | Status |
| --- | --- | --- | --- |
| S-1 | The embedded server speaks plain HTTP, so anything on the same Wi-Fi can read a session cookie or an API key in transit. | High | **Fixed** — opt-in TLS, plaintext LAN refused by default |
| S-2 | CORS was `Access-Control-Allow-Origin: *` (with `null` allowed), so any web page the owner visited could call the gateway. | High | **Fixed** |
| S-3 | No `Host`/`Origin` validation: a DNS-rebinding page could reach the loopback server. | High | **Fixed** |
| S-4 | `PATCH /settings` wrote every key, so a limited token could disable the opt-out list or move the server onto the LAN. | High | **Fixed** |
| S-5 | Webhooks had no signature and no SSRF protection. | High | **Fixed** |
| S-6 | WebSocket clients received **all** events regardless of their API-key scopes. | Medium | **Fixed** |
| S-7 | Handler exceptions were returned to the client verbatim (stack/DB text). | Medium | **Fixed** |
| S-8 | `POST /calls/dial` accepted emergency numbers. | Medium | **Fixed** |
| S-9 | `cancel`/`retry` resolved the wrong row and always 404'd; `/sms/messages/{id}/cancel` could never cancel. | Low (functional) | **Fixed** (found by this test suite) |
| S-10 | Schema change (message templates) had no migration path. | Medium | **Fixed** — `MIGRATION_1_2`, no destructive fallback |
| S-11 | `callCapablePhoneAccounts` was read without a permission check. | Low | **Fixed** (found by `lintDebug`) |

## What protects the gateway now

### Authentication

- **Password**: PBKDF2 hashing in `core:security` (`PasswordHasher`, 4 tests), never stored in plaintext, constant-time comparison.
- **Lockout**: `LoginThrottle` — 3 failures → 60 s lock with exponential growth; `RateLimitAndThrottleTest`.
- **Sessions**: random token in an `HttpOnly; SameSite=Strict` cookie. Every mutation also requires the `X-OSG-CSRF` header returned at login. Verified end-to-end over TCP: `sessionCookieRequiresCsrfForMutations`.
- **API keys**: `osg_<prefix>_<secret>`; only `SHA-256(secret)` is stored. Expiry, revocation and `lastUsedAt` are enforced per request; extracted key parsing is unit-tested (3 tests). Authentication attempts are rate limited (60 capacity, 1/s refill) so offline guesses are slow and online guessing is bounded.
- **Scopes**: 14 scopes; every route declares the scope it needs and the router enforces it (`apiKeyScopesAreEnforced`). `sessionOnly` routes (password change, session info, logout) reject API keys entirely.

### Transport and request handling

- Loopback bind by default; LAN requires an explicit, audited setting change.
- `HttpGuard` rejects a missing `Host`, a cross-site `Origin`, a `null` origin, an origin whose port differs, and — on a loopback-only server — any `Host` that is not a loopback name. API clients that send no `Origin` (curl, SDKs, n8n) are unaffected.
- `Content-Length` above 256 KiB → 413 before the body is read.
- The legacy prefix match on `api/v1` was tightened so `/api/v1abc` cannot match.

### Egress (webhooks)

- `UrlValidator` requires `https`, blocks loopback, link-local, `10/8`, `192.168/16`, `172.16/12` and the cloud metadata address. Redirects are disabled (`instanceFollowRedirects = false`), which closes the redirect-to-metadata trick.
- Every delivery is signed: `X-OSG-Signature: t=<ts>,v1=<hex HMAC-SHA256("<ts>.<body>")>`, plus `X-OSG-Delivery` for de-duplication. Receivers reject timestamps outside a 300 s window. The receiver side is implemented once (`WebhookDispatcher.verify`) and reused by the SDKs; HMAC output is pinned in a test against an independent `openssl` computation.
- Failures back off 30 s → 2 min → 10 min → 1 h, capped at 5 attempts.

### Data at rest

- API-key digests, sessions and webhook secrets go through `KeystoreSecretStore` (Android Keystore) where available.
- Backups are encrypted with AES-256-GCM and a PBKDF2-SHA256 key (120 000 iterations, fresh 16-byte salt and 12-byte IV per export). A wrong passphrase or a tampered byte fails the GCM tag and returns null — never partial data (`PolicyTest`, 5 tests).
- No secret is ever written into a backup, a log or an event payload; `Redactor` truncates identifiers and scrubs bearer tokens from messages.

### Honesty as a control

A gateway that silently "succeeds" at something it did not do is a safety
problem: a caller believes an SMS went out. Therefore:

- `SEND_OUTCOME_UNKNOWN` is terminal for the API; `retry` returns 409 with an explanation. Delivery is never optimistically recorded.
- Unsupported capabilities answer `capability_unsupported` / 501 with a reason.
- Emergency numbers cannot be dialled remotely, at all.

## S-1 (fixed): TLS for LAN access

The server still defaults to plaintext **loopback** HTTP, where traffic does not
leave the device. LAN access now requires a certificate:

- The owner imports a PKCS#12 bundle in Settings (`TlsSupport`); the password is
  held in the Android Keystore. No certificate or private key ships in the APK.
- `EmbeddedGatewayServer` calls `makeSecure()` with TLS 1.2/1.3, so the socket
  never accepts cleartext HTTP (verified by `TlsServerTest`).
- `TlsSupport.lanRejectionReason` blocks binding to `0.0.0.0` when no valid
  certificate exists. The `server.allow_insecure_lan` override is **not** in
  `SettingsPolicy`, so a leaked settings token cannot disable TLS remotely.
- `HttpGuard` now expects an `https` origin when the socket is secure, so the
  same-origin check stays correct behind TLS.
- Diagnostics, the app settings screen and `GET /device/status` expose the
  SHA-256 fingerprint (`tls_fingerprint`) for out-of-band pinning.
- An expired certificate, a wrong password or a key store without a private key
  is reported as a problem and the server refuses to bind to the LAN; it never
  silently falls back to HTTP.

Residual: the owner is responsible for trusting the certificate on client
devices and for its renewal. A self-signed certificate produces a browser
warning until installed as a trusted CA — that is a deployment choice, not a
bypass.

## Residual risks accepted for this build

| Risk | Why it is accepted | Mitigation available to the user |
| --- | --- | --- |
| A rooted device or a debug build can read app storage | Android model | Don't root; don't ship a debug APK |
| `allow_lan` exposes the port to the Wi-Fi | feature requested by owners | TLS is required; the owner still chooses who trusts the certificate |
| OEM battery optimisers kill the service | platform behaviour | disable battery optimisation for the app |
| Webhook receiver can be slow (8 s timeouts) | limits blast radius | deliveries run off the request path |
| No certificate pinning for webhooks | user-supplied endpoints | use HTTPS endpoints you control |

## Test evidence for the security claims

| Claim | Test |
| --- | --- |
| Health is anonymous, everything else needs credentials | `EmbeddedServerTest.healthEndpointIsAnonymousAndServedOverTcp`, `protectedEndpointWithoutCredentialsIs401` |
| Scope enforcement | `apiKeyScopesAreEnforced` |
| Revoked and expired keys rejected | `revokedAndExpiredKeysAreRejected` |
| CSRF required for session mutations | `sessionCookieRequiresCsrfForMutations` |
| Session-only routes reject API keys | `sessionOnlyRouteRejectsApiKeys` |
| Origin / null-origin / rebinding rejected | `crossSiteOriginIsRejected`, `nullOriginIsRejected`, `dnsRebindingHostHeaderIsRejected`, `PolicyTest` (9 tests) |
| Body limit | `oversizedBodyIsRejectedWith413` |
| Concurrency does not corrupt state | `concurrentRequestsAreServedIndependently` (20 threads) |
| WebSocket needs auth and honours scopes | `websocketRequiresAuthentication`, `websocketAcceptsAValidApiKey`, `broadcastDoesNotLeakEventsOutsideTheClientScope` |
| Webhook signatures, replay window, tamper detection, SSRF | `WebhookTest` (12 tests) |
| Backup fails closed | `PolicyTest` (5 tests) |
| Emergency numbers blocked | `PolicyTest.emergencyNumbersAreRecognised` |
| Settings cannot be abused | `PolicyTest` (3 tests) |

## Additional controls in this release

- **Send throttle** (`SendThrottle`): 30 requests then 0.5/s refill per API
  client on `/sms/send` and `/sms/bulk`, independent of the 60-request auth
  budget.
- **Sandbox Mode**: the queue records `SANDBOXED` rows and never creates an
  outgoing job; call control records `SANDBOX` and never calls Telecom. Covered
  by `MessageQueueTest.sandboxModeRecordsSyntheticMessagesAndNeverSends`.
- **Sanitized diagnostics** (`DiagnosticReport`): excludes message bodies, phone
  numbers, contacts, keys, webhook URLs and TLS secrets.
- **Permission surface**: `RECORD_AUDIO` removed; see `PERMISSION_AUDIT.md`.

## Recommended next steps (in order)

1. Resolve webhook hosts after DNS and reject private answers, not only literal
   host strings.
2. Certificate rotation guidance in the app (expiry reminder before the
   certificate lapses).
3. A full accessibility pass on the in-call, diagnostics, contacts and analytics
   screens.
4. Migrate the Room database to SQLCipher if the threat model includes offline
   extraction from a rooted device (see `PRIVACY.md`).
