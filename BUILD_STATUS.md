# Build status

**Last verified:** 2026-12-06, macOS (Apple Silicon), on the hardening working
tree (`0.1.0-alpha`) that adds TLS, Sandbox Mode, the permission audit and the
release pipeline.

This file records what was actually executed. Nothing is claimed here that was
not run. Details and failure analysis: [`TEST_REPORT.md`](TEST_REPORT.md).

## Verified in this workspace

| Check | Command | Result |
| --- | --- | --- |
| Unit + integration tests | `gradle testDebugUnitTest` | **PASS** — 111 tests, 11 suites, 0 failures |
| Lint | `gradle :app:lintDebug` | **PASS** — 0 errors, 73 warnings |
| Debug APK | `gradle :app:assembleDebug` | **PASS** — `app-debug.apk`, 60,250,988 B (57.5 MiB) |
| Release build | `gradle :app:assembleRelease` | **PASS** — `app-release-unsigned.apk`, 2,827,055 B (2.70 MiB) |
| Python SDK runtime | `python3 sdk/tests/smoke_test.py` | **PASS** — 10/10 against a contract mock (not the real gateway) |
| JavaScript SDK runtime | `bun sdk/tests/smoke_test.mjs` | **PASS** — 10/10 against a contract mock (not the real gateway) |
| Debug signature | `apksigner verify --print-certs` | **PASS** — `CN=Android Debug`, SHA-256 `e54382e4…08ce` |
| Release signature | `apksigner verify` | **EXPECTED FAIL** — `DOES NOT VERIFY / Missing META-INF/MANIFEST.MF` (unsigned by design; no signing configuration supplied) |
| Package / version | `aapt2 dump badging` | `com.opensim.gateway.debug`, `0.1.0-alpha-debug`, minSdk 29, targetSdk 35 |
| Permission removal | `aapt2 dump badging` | `RECORD_AUDIO` absent |
| Instrumentation test compile | `gradle :app:compileDebugAndroidTestKotlin` | **PASS** (compiled, **not executed**) |

The release build confirms R8 and resource shrinking still work: 57.0 MiB
unminified → 2.70 MiB minified. R8 is not runtime-verified (no device).

### Test suites actually executed

| Suite | Module | Tests |
| --- | --- | --- |
| `EmbeddedServerTest` | gateway | 18 |
| `PolicyTest` | gateway | 29 |
| `MessageQueueTest` | gateway | 17 |
| `WebhookTest` | gateway | 12 |
| `RouterTest` | gateway | 8 |
| `WebhookUrlValidatorTest` | gateway | 6 |
| `TlsServerTest` | gateway | 6 (new) |
| `RateLimitAndThrottleTest` | gateway | 3 |
| `ApiKeyParsingTest` | gateway | 3 |
| `MessageStatusTest` | core:models | 5 |
| `PasswordHasherTest` | core:security | 4 |

`EmbeddedServerTest`, `TlsServerTest` and `WebhookTest` talk to **real sockets**
on `127.0.0.1` — a NanoHTTPD server under test (plain and TLS) and a raw HTTP
receiver — so routing, authentication middleware, origin guards, the body limit,
the WebSocket handshake, TLS handshakes, webhook signatures and retry backoff are
exercised on the production code path.

## New in this round

- **TLS (S-1 fixed):** `TlsSupport` loads an owner-supplied PKCS#12 bundle,
  `EmbeddedGatewayServer.makeSecure()` serves it, `HttpGuard` expects `https`
  origins, and plaintext LAN binding is refused unless the app-only override is
  set. Fingerprint shown in Settings/Diagnostics and `GET /device/status`.
- **Sandbox Mode:** queue records `SANDBOXED`, never creates a job; call control
  records `SANDBOX` without Telecom; persistent UI banner; `"sandbox"` in API
  responses; covered by two queue tests.
- **Permission audit:** `RECORD_AUDIO` removed; `PERMISSION_AUDIT.md` documents
  every remaining permission, including declared-only entries.
- **Send throttle:** per-client limit on `/sms/send` and `/sms/bulk`.
- **Diagnostics:** TLS/sandbox/foreground-service state plus a sanitized export.
- **Release engineering:** conditional out-of-repo signing, CI signature
  verification and checksums, draft-only tag release workflow.

## Not verified

- **No physical device and no emulator.** The APKs were never installed. No real
  SMS, call, `InCallService` interaction, incoming-call notification, foreground
  service survival, Keystore operation, TLS handshake on Android or browser
  session on a phone has been observed. `REAL_DEVICE_TEST_PLAN.md` is the script
  that closes this.
- **No instrumented (`androidTest`) run.** `MigrationTest` compiles but was not
  executed: `DEVICE_TEST_REQUIRED`. The migration SQL was therefore not run
  against a real SQLite/Room instance in this workspace.
- **SDK runtime against the real gateway.** The Python and JavaScript SDKs were
  exercised at runtime against local contract mocks (`sdk/tests/`), which proves
  transport, 401/422 mapping, timeouts and webhook verification but **not**
  integration with a running gateway on a device. PHP is not installed, so the
  PHP SDK was not run at all. The n8n node was not executed (Node on this machine
  is broken — `libsimdjson.34.dylib` missing).
- **Signed release APK.** Not produced: no owner-approved signing material.
- **Signed-in public release.** None were published; `release.yml` creates a
  draft only.
