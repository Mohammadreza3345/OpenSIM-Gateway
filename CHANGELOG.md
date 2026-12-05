# Changelog

Format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/); versions
follow [Semantic Versioning](https://semver.org/).

## [Unreleased]

Nothing yet.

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
