# Changelog

Format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/); versions
follow [Semantic Versioning](https://semver.org/).

## [Unreleased]

First physical-device run (Samsung SM-A528B, Android 14) on 2026-12-09.
Outgoing calls with hold/resume/DTMF/hangup, SMS send with delivery and cancel,
the emergency refusal and the web panel were observed working. The defects it
found are fixed below.

### Fixed

- The `DIALER` role could never be granted: RoleManager resolves a bare
  `ACTION_DIAL` intent and the manifest only answered `tel:` URIs, so the app
  was rejected as "not qualified". A second, data-less intent filter was added.
- `POST /calls/dial` returned an app-generated id, not the id the `InCallService`
  gave the call, so `hold`, `resume`, `dtmf` and `hangup` always answered
  `404 not_found`. The endpoint now waits for the registry entry and returns it.
- A call placed as the default dialer without a phone account stalled in
  `SELECTING_ACCOUNT` and never reached the callee. The phone account is now
  resolved up front (requested SIM, else the default outgoing account).
- `SENT → DELIVERED` erased `sent_at`, because `MessageDao.updateStatus` wrote
  every column including the null timestamp. Both timestamps now use `COALESCE`.

### Added

- The web panel offers the `calls:control` scope when an API key is created.

## [1.1.0] — 2026-12-05

Audit and hardening round. No device testing yet: see `TEST_REPORT.md`.

### Added

- `InCallService` (`OpenSimInCallService`) with a real `CallRegistry`, an in-call
  screen, hold/resume/DTMF and an incoming-call notification with a
  full-screen intent. Returns `501 capability_unsupported` when the dialer role
  is not held.
- Call history recording, call events, and `tel:` / `ACTION_DIAL` handling in
  the app.
- Message templates (`message_templates`, schema v2 + `MIGRATION_1_2`), with
  `template_id`/`variables` on `/sms/send` and CRUD at `/sms/templates`.
- Automation engine (reply / forward / publish_event) with conditions, priority,
  per-rule hourly limits and a run log.
- Encrypted backup: AES-256-GCM + PBKDF2, `OSGB1` envelope, `/backup/export` and
  `/backup/restore`, secrets excluded.
- Device diagnostics endpoint and screen; contacts screen; analytics screen.
- Request-origin guard (`HttpGuard`): cross-site `Origin`, `null` origin and
  DNS-rebinding `Host` are rejected; the permissive CORS header is gone.
- Settings write allowlist; unwritable keys are reported in `rejected[]`.
- Webhook signatures (`X-OSG-Signature`), delivery ids, replay window and SSRF
  validation; retry backoff is unit-tested.
- Per-scope WebSocket filtering (`requiredScopeFor`).
- Emergency-number refusal for remote dialling.
- SDKs: Python (`sdk/python`), JavaScript (`sdk/javascript`), PHP
  (`sdk/php`), each with a webhook verifier; n8n node in `integrations/n8n`.
- Integration tests over real sockets: `EmbeddedServerTest` (18) and
  `WebhookTest` (12); policy tests `PolicyTest` (29); queue tests
  `MessageQueueTest` (15). 103 tests total.
- `FEATURE_MATRIX.md`, `SECURITY_AUDIT.md`, `REAL_DEVICE_TEST_PLAN.md`,
  `RELEASE_CHECKLIST.md`, `TEST_REPORT.md`.
- OpenAPI: 65 documented paths (was 45).

### Fixed

- `cancel()` and `retry()` looked up the outgoing job by message id, so
  `POST /sms/messages/{id}/cancel` always answered 404. Found by the new queue
  tests.
- `callCapablePhoneAccounts` was read without a `READ_PHONE_STATE` check. Found
  by `lintDebug`.
- Handler exceptions no longer return internal text to the client.

### Changed

- `:gateway` now owns request authentication (`RequestAuthenticator`), so the
  production auth path is the one under test.
- Release build enables R8 and resource shrinking: 2.68 MiB APK.

### Known limitations

- Still no device testing; the in-call features are code-complete but unproven
  on hardware.
- The embedded server is HTTP-only; LAN mode is cleartext (`SECURITY_AUDIT.md`
  S-1).
- MMS, RCS, two-sided call recording, SIP/VoIP media and the GSM↔SIP bridge
  remain unimplemented or unsupported.

## [1.0.0] — 2026-12-05

First buildable release. Read [`BUILD_STATUS.md`](BUILD_STATUS.md) before
relying on it: it has been built and unit-tested, but not yet run on a physical
phone.

### Added

- Native Android app (Kotlin, Jetpack Compose, Material 3, minSdk 29,
  compileSdk/targetSdk 35).
- SMS send queue with an explicit lifecycle: `QUEUED` → `SENDING` → `SENT` →
  `DELIVERED`, plus `FAILED`, `CANCELLED`, `DELIVERY_UNKNOWN` and
  `SEND_OUTCOME_UNKNOWN`.
- Idempotency keys, exponential-backoff retries for definite failures, hourly and
  daily send caps, opt-out list, scheduled messages, queue pause/resume.
- Multi-SIM selection by slot or subscription id for sends and calls.
- Embedded HTTP server (NanoHTTPD) bound to loopback by default, with an
  opt-in LAN mode.
- REST API v1: 49 routes across 12 groups with bearer API keys and 14 scopes.
- WebSocket event stream at `/api/v1/events` with an authenticated handshake.
- HMAC-SHA256 signed webhooks with SSRF URL validation and a delivery attempt
  log.
- Web panel packaged inside the APK — no CDN, no external hosting.
- Room database with a migrations framework and exported schema.
- Security: PBKDF2-HMAC-SHA256 passwords, SHA-256 API key digests, Android
  Keystore for webhook secrets, HttpOnly + SameSite=Strict sessions with a CSRF
  header for mutations, per-key and per-login rate limiting.
- English and Persian (RTL) resources.
- Foreground gateway service with a boot receiver and WorkManager jobs.
- Unit tests: 29 across 6 suites (password hashing, message lifecycle, routing
  and scopes, rate limiting, login throttling, webhook URL validation, API key
  parsing).
- Documentation: `README.md`, `README.fa.md`, `ARCHITECTURE.md`,
  `CAPABILITIES.md`, `PROJECT_SPEC.md`, `SECURITY.md`, `PRIVACY.md`,
  `BUILD_STATUS.md`, `DEVICE_COMPATIBILITY.md`, `docs/API.md`,
  `openapi/openapi.yaml`.
- GitHub Actions workflow building the APK and running unit tests and lint.

### Known limitations

- InCallService controls (answer/reject/hangup/hold/DTMF) are not implemented;
  the API returns `501` for them.
- MMS send/receive is not implemented.
- Two-sided cellular call recording is not possible through public Android APIs
  and is reported as unsupported.
- SIP/VoIP is not bundled; the GSM↔SIP bridge is not implemented.
- No device testing has been performed.

### Fixed

- `gateway` and `telephony` now export Room and NanoHTTPD as `api` dependencies
  so downstream modules compile against their public supertypes.
- Handler exceptions no longer leak their message text to API clients.
- A KDoc containing `/api/v1/**` opened a nested Kotlin comment and broke
  compilation; the text is now literal.
