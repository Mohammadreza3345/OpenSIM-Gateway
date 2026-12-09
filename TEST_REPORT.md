# Test report

Run: 2026-12-06 (hardening round; original run 2026-12-05), macOS (Apple Silicon),
JDK 17 (Homebrew `openjdk@17`),
Gradle 8.11.1 (local install — the wrapper could not download its distribution
in this environment), Android Gradle Plugin 8.7.3, Kotlin 2.0.21.

Every number below comes from a command that was actually executed. Sections 1–5
are JVM runs. Section 6 is the first **physical-device** run (2026-12-09), and it
covers only part of the device plan.

---

## 1. Unit and integration tests

```
gradle testDebugUnitTest --console=plain    → BUILD SUCCESSFUL
```

| Suite | Module | Tests | Failures | Time |
| --- | --- | --- | --- | --- |
| `EmbeddedServerTest` | gateway | 18 | 0 | 6.1 s |
| `PolicyTest` | gateway | 29 | 0 | 1.2 s |
| `MessageQueueTest` | gateway | 17 | 0 | 0.02 s |
| `WebhookTest` | gateway | 12 | 0 | 0.03 s |
| `RouterTest` | gateway | 8 | 0 | 0.004 s |
| `WebhookUrlValidatorTest` | gateway | 6 | 0 | 0.00 s |
| `TlsServerTest` (new) | gateway | 6 | 0 | 0.5 s |
| `RateLimitAndThrottleTest` | gateway | 3 | 0 | 0.00 s |
| `ApiKeyParsingTest` | gateway | 3 | 0 | 0.00 s |
| **gateway subtotal** | | **102** | **0** | **≈ 8 s** |
| `MessageStatusTest` | core:models | 5 | 0 | — |
| `PasswordHasherTest` | core:security | 4 | 0 | — |
| **Total, all modules** | | **111** | **0** | |

The two `core:` suites run in their own modules under the same task; they were
already green and are unchanged by this round.

### What the new suites actually exercise

**`EmbeddedServerTest` (18)** — starts a real `EmbeddedGatewayServer` on
`127.0.0.1` with a raw `Socket` client, so the router, the authentication
middleware and NanoHTTPD itself are on the tested path:

- anonymous `/health`; 401 without credentials; 404/405
- scope enforcement, including the scope name in the error body
- JSON validation (`message is required`), non-JSON body → 422
- revoked key → 401, expired key → 401 (the revocation uses the real key id from the DAO)
- CSRF: cookie alone → 403 `csrf_failed`, cookie + `X-OSG-CSRF` → 202
- session-only route rejects API keys
- 400 KiB body → 413 `payload_too_large`
- cross-site `Origin` → 403, `Origin: null` → 403, same-origin → 200
- DNS-rebinding `Host` header → 403
- 20 threads × `POST /sms/send` → every request 202
- WebSocket: unauthenticated upgrade is closed with 1008 and receives no frame;
  a valid key gets the `welcome` frame; a `sms:read` socket receives
  `sms.received` but **not** `call.incoming`

**`WebhookTest` (12)** — a raw `ServerSocket` HTTP receiver plus the production
`WebhookDispatcher`, so the real `HttpURLConnection` path is covered:

- all four signature headers are present and the body is JSON-escaped
- the receiver-side `verify()` accepts the delivery, and rejects a wrong secret,
  a tampered body, and a timestamp 10 000 s off
- HMAC output pinned against an independent `openssl dgst -sha256 -hmac` value
- disabled hooks and non-matching event filters are skipped; `*` matches
- HTTP 500 → attempt recorded with `nextRetryAt = now + 30 s`, `consecutiveFailures = 1`
- `retryPending()` does nothing before the backoff, re-delivers after it, marks
  the body `"replay":true` and increments `attemptNumber`
- a closed port records a failure without a response code
- a missing signing secret records a failure and does **not** schedule a retry
- SSRF: loopback, `localhost`, `192.168.`, `10.`, `172.16.`, `169.254.169.254`,
  `http://` and malformed URLs are rejected; a public `https://` host passes;
  a blocked URL never reaches the network

**`PolicyTest` (29)** — the pure policy objects: `HttpGuard` (9),
`SettingsPolicy` (3), `EmergencyNumbers` (2), `TemplateRenderer` (3),
`BackupCodec` (5), `SimResolver` (5), `RealtimeScopes` (1). The backup tests
prove that a wrong passphrase, a single flipped bit and a truncated envelope all
return null instead of partial data, and that two encryptions of the same plaintext
differ (fresh salt/IV).

**`MessageQueueTest` (15)** — queue state machine with in-memory DAOs that
implement the real Room interfaces: enqueue, limits, opt-out, idempotency,
`SEND_OUTCOME_UNKNOWN` is not retryable, stale `SENDING` → `DELIVERY_UNKNOWN`,
scheduling, cancel/retry.

### Failures found on the first run — and what they were

The suite was not green on the first execution; that is the point of writing it.

| Test | Failure | Verdict |
| --- | --- | --- |
| `EmbeddedServerTest.websocketRequiresAuthentication` | expected 401, got 101 | **Test wrong.** NanoWSD completes the RFC 6455 upgrade before the application sees it, so the server accepts and then closes with 1008. The test now asserts exactly that: no welcome frame, close code 1008. |
| `MessageQueueTest.cancelAndRetryRespectTheStateMachine` | `cancel()` returned 404 | **Product bug.** `cancel` looked the job up with `jobs.findById(messageId)`, but job ids are `job_…` and only the row's `messageId` links them. `DELETE /sms/messages/{id}` could never cancel anything. |
| `MessageQueueTest.sendOutcomeUnknownCannotBeRetried` | `not_found` instead of `conflict` | Same root cause in `retry()`. |

Both were fixed in `MessageQueueService` (look up by `messageId`, with a
`findById` fallback for legacy rows) rather than by weakening the assertions.

## 2. Lint

```
gradle :app:lintDebug --console=plain    → 0 errors, 72 warnings
```

The first run reported **1 error**:
`MissingPermission` at `AndroidPorts.kt:192` — `callCapablePhoneAccounts` was
read without checking `READ_PHONE_STATE`. Fixed by guarding the lookup with
`ContextCompat.checkSelfPermission` and a `runCatching`, falling back to the
platform default SIM.

The 72 remaining warnings are all non-blocking: "a newer version of X is
available" for the pinned dependency catalog (66), plus adaptive-icon and
`dataSync` foreground-service advisories. None indicates a defect in this code,
and the dependency versions were deliberately left alone.

## 3. Builds

```
gradle :app:assembleDebug :app:assembleRelease --console=plain   → BUILD SUCCESSFUL (2m 2s)
```

| Artifact | Size | Notes |
| --- | --- | --- |
| `app/build/outputs/apk/debug/app-debug.apk` | **60,250,988 B (57.5 MiB)** | unminified, Compose + debug symbols; signed with the debug key |
| `app/build/outputs/apk/release/app-release-unsigned.apk` | **2,827,055 B (2.70 MiB)** | R8 + resource shrinking, unsigned |

The 21× size difference confirms R8 is doing real work (`isMinifyEnabled` and
`isShrinkResources` are on for release). The release APK is unsigned because no
signing key exists in this workspace — see `RELEASE_CHECKLIST.md`.

## 4. Not tested (be clear about this)

- **No emulator, and only one phone.** As of 2026-12-09 the APK has been installed
  on a Samsung SM-A528B and the following were observed: role grant, sending and
  cancelling SMS, an outgoing call with hold/resume/DTMF/hangup, and the web
  panel over loopback (section 6). Receiving an SMS, an incoming call, the
  incoming-call notification, the foreground service surviving Doze/OEM killers,
  LAN/TLS on the phone, schema migration and Keystore behaviour under restart
  were **not** executed.
- **No instrumented (`androidTest`) run.** `app/src/androidTest/.../MigrationTest.kt`
  now exists and compiles, but no emulator or device was attached, so it was not
  executed. The DAOs are still exercised through in-memory implementations of the
  *interfaces*; the generated Room SQL is not executed by the JVM tests.
  `MIGRATION_1_2` is therefore **written and compiled, not run** — status
  `DEVICE_TEST_REQUIRED`.
- **No load test.** Concurrency is 20 requests, not a throughput measurement.
- **No fuzzing** of the JSON or multipart parsers.
- **Webhook retries are tested with a fake clock**, not with real 30 s waits.

`REAL_DEVICE_TEST_PLAN.md` is the script that closes the largest remaining gap.

## 5. Hardening round (2026-12-06)

### Passed

- `gradle :gateway:testDebugUnitTest` — 102 gateway tests, 0 failures, including
  the six new `TlsServerTest` cases and the two new sandbox queue cases.
- `gradle :app:testDebugUnitTest` and the whole `testDebugUnitTest` task — 111
  tests across 11 suites, 0 failures.
- `gradle :app:compileDebugAndroidTestKotlin` — the migration test compiles.
- `gradle :app:lintDebug` — 0 errors, 73 warnings (one more warning than before;
  all are dependency/AGP version advisories, none is a permission or API defect).
- `gradle :app:assembleDebug :app:assembleRelease` — both succeed.
- `apksigner verify --print-certs app-debug.apk` — valid debug signature.
- `apksigner verify app-release-unsigned.apk` — fails as expected (unsigned);
  this is reported as a limitation, not a pass.
- `aapt2 dump badging app-debug.apk` — `0.1.0-alpha-debug`, minSdk 29,
  targetSdk 35; `RECORD_AUDIO` is no longer present.

### New coverage

| Behaviour | Test |
| --- | --- |
| TLS socket serves HTTPS with the configured certificate | `TlsServerTest.httpsRequestSucceedsWithTheConfiguredCertificate` |
| An untrusted client fails the handshake | `TlsServerTest.anUntrustedCertificateIsRejectedByAClientThatDoesNotTrustIt` |
| Cleartext HTTP gets no HTTP response on the TLS port | `TlsServerTest.plainHttpClientCannotTalkToTheTlsPort` |
| Server exposes a SHA-256 fingerprint | `TlsServerTest.serverReportsTlsAndFingerprint` |
| A wrong key-store password is a reported problem | `TlsServerTest.aWrongKeyStorePasswordIsReportedAsAProblemNotASuccess` |
| LAN without TLS is refused unless overridden | `TlsServerTest.lanWithoutTlsIsRejectedUnlessExplicitlyAllowed` |
| Sandbox never queues, dispatches or retries | `MessageQueueTest.sandboxModeRecordsSyntheticMessagesAndNeverSends` |
| Sandbox works with no SMS permission and exhausted limits | `MessageQueueTest.sandboxModeWorksWithoutSmsPermissionOrLimits` |

### Still not tested

- Device/emulator: migration execution, TLS on Android's Conscrypt, Keystore
  secret storage, real SMS and calls, foreground service survival.
- SDK runtime against the real gateway: the Python and JavaScript SDKs ran
  against contract mocks (`sdk/tests/smoke_test.py`, `sdk/tests/smoke_test.mjs`),
  10/10 checks each, but **not** against a running gateway. PHP is not installed;
  the n8n node was not executed because Node is broken on this machine.
- A signed release APK: no owner-approved signing material exists.

## 6. First physical-device run — 2026-12-09

**Device:** Samsung SM-A528B (Galaxy A52s 5G), Android 14 (API 34), serial
`RZCRA06GRSD`, two SIMs (IR-MCI slot 0, Irancell slot 1). Debug APK,
`adb install -r`, `adb forward tcp:8443 tcp:8443`, requests sent with `curl`
from the host.

### Observed working

- Install over the previous build; app relaunch; empty crash buffer.
- `DIALER` role granted (`cmd role get-role-holders` and
  `dumpsys telecom` → `mDefaultDialerCache` User 0).
- `/health` 200, anonymous `/device/status` 401, panel `/` 200 `text/html`,
  `/device/capabilities` with `default_dialer=true` and `sim_count=2`.
- Three real SMS: `QUEUED → SENT → DELIVERED`, with `sent_at` and
  `delivered_at` both present after delivery.
- Queued SMS cancelled → `CANCELLED`, never arrived.
- Request without `sms:manage` → 403 `insufficient_scope`.
- `POST /calls/dial {"to":"112"}` → 403 `emergency_call_blocked`.
- Outgoing call: 202, radio `mCallState=2`, `/calls/active` listed the same
  `call_id`; `hold` 200 `on_hold:true`, `resume` 200 and state `ACTIVE`,
  `dtmf` 200, `hangup` 200 → `ENDED`, `/calls/active` empty, `mCallState=0`.
- History row: `ENDED`, `ended_at` set, `duration_seconds=24`, `ANSWERED`.
- `assembleDebug`, `lintDebug` and `testDebugUnitTest` after the fixes: BUILD
  SUCCESSFUL.

### Defects this run found

| Symptom | Cause | Fix |
| --- | --- | --- |
| `cmd role add-role-holder` refused: "not qualified" | manifest had only a `tel:` `ACTION_DIAL` filter; RoleManager probes the bare intent | data-less `ACTION_DIAL` intent filter in `AndroidManifest.xml` |
| every `hold`/`resume`/`hangup` → 404 | `/calls/dial` returned an id the registry never saw | return the registry id, waiting up to 1.5 s for it |
| call stuck in `SELECTING_ACCOUNT`, callee never rang | no `PhoneAccountHandle` passed as default dialer | resolve the requested or default outgoing account first |
| `sent_at` null after `DELIVERED` | `updateStatus` wrote `sentAt = null` | `COALESCE(:sentAt, sentAt)` / same for `deliveredAt` |

### Not run on the device

Steps 3 (interactive role dialogs), 8 (login + CSRF), 10 (scope matrix),
13–15 (airplane mode, multipart, opt-out), 17–19 (receive SMS, webhooks,
automation), 21 (incoming call), 24–30 (background survival, reboot, backup,
migration). `REAL_DEVICE_TEST_PLAN.md` keeps the open items.
