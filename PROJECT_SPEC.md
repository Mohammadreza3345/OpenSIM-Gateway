# PROJECT_SPEC.md

The working specification for OpenSIM Gateway. It is a condensed, operational
form of the master prompt that started the project; the full text is preserved in
the repository history (`docs/SPEC_FULL.md` when available) and this file is the
version future sessions must follow.

## 1. Mission

Build a complete, modular, open-source Android communication platform that turns
a phone into a self-hosted SMS/call gateway: native SMS app, embedded HTTP server,
REST API, WebSocket events, webhooks, automation, dual-SIM management, an
embedded web panel, and — where Android genuinely permits it — VoIP and call
recording.

Not a prototype, not a mockup, not a landing page. Real native code, real Android
integrations, real persistence, real security controls.

## 2. Principles (binding)

1. Free software (GPL-3.0), no mandatory subscription, API, VPS or cloud account.
2. No mandatory Firebase, no root for core features.
3. Local-first, privacy-first; LAN access requires explicit opt-in.
4. Multiple SIM cards supported; per-request SIM selection.
5. Strong authentication and authorization; no default password.
6. Honest reporting of Android platform limitations.
7. No ads, no third-party tracking, no covert recording, no hidden surveillance.
8. One APK contains the core product.

## 3. Stack

Kotlin · Android SDK · Jetpack Compose · Material 3 · Gradle Kotlin DSL ·
Coroutines/Flow · MVVM + clean boundaries · Room/SQLite · DataStore ·
manual DI (`AppContainer`) · kotlinx.serialization · NanoHTTPD (+WebSocket) for
the embedded server · Android Keystore · WorkManager · Foreground Service ·
Telephony/Telecom APIs · JUnit · GitHub Actions.

minSdk 29, compileSdk/targetSdk 35, JDK 17, pinned versions in
`gradle/libs.versions.toml`.

Ktor Server was evaluated and rejected: no maintained engine is proven reliable on
Android. NanoHTTPD is small, maintained and Android-compatible, and is verified by
the passing build and unit tests.

## 4. Architecture

```
app/            Compose UI, onboarding, service, Android port implementations
core/common     ApiResult/ApiError, ids, redaction, clock
core/models     Domain models, message lifecycle, event types
core/database   Room entities/DAOs/migrations
core/security   Keystore secrets, PBKDF2, API key digests, scopes
telephony       SmsManager, SIM inventory, provider reads, role helper
gateway         Ports, queue state machine, REST, WS, webhooks, server
```

Ports (`SmsTransport`, `SmsInboxPort`, `CallTransport`, `ContactsPort`,
`DeviceInfoPort`, `RecordingPort`, `MutableSecretStore`) keep the gateway module
free of Android classes so the protocol logic is unit-testable on the JVM.
Production binds real Android implementations; tests bind fakes.

## 5. Message lifecycle (authoritative)

```
QUEUED → SENDING → SENT → DELIVERED
              ↘ FAILED (retryable, bounded backoff)
              ↘ SEND_OUTCOME_UNKNOWN (never auto-retried)
QUEUED → CANCELLED
SENDING → DELIVERY_UNKNOWN (no callback within the watchdog window)
```

Rules:
- `202 Accepted` + `QUEUED` on enqueue; never "delivered".
- Idempotency key prevents duplicate jobs.
- Per-hour and per-day limits enforced before enqueue.
- Opt-out list blocks sending.
- Ambiguous dispatch outcome is never retried automatically.

## 6. API surface

`/api/v1` with a consistent envelope, Bearer API keys with scopes, pagination
(`limit`, `offset`), explicit structured errors, and 501 for unsupported device
capabilities.

Implemented groups: `device`, `sms`, `calls`, `recordings`, `contacts`,
`automations`, `webhooks`, `statistics`, `events`, `api-keys`, `settings`,
`auth`, plus `/health`.

## 7. Security requirements

- Keystore-backed secret storage; PBKDF2 password hashing; SHA-256 API key digests.
- Scopes: device/sms/calls/contacts/recordings/automations/webhooks/settings/admin.
- CSRF on session mutations, strict CORS, request size limits, login lockout,
  per-key rate limits, audit log with redaction, SSRF validation for webhooks.
- Remote call control disabled by default (no scope granted unless chosen).

## 8. Milestones

1. Foundation — Gradle, modules, theme, onboarding, DB, security, docs. ✅
2. Messaging — send/receive, conversations, queue, dual SIM, scheduling. ⏳ partial
3. Embedded gateway — server, auth, SMS API, webhooks, WS, web panel. ✅
4. Phone — dialer role, InCallService, call API. ❌ not implemented
5. Administration — contacts, analytics, templates, automation, backups. ⏳ partial
6. Reliability — service lifecycle, recovery, diagnostics. ⏳ partial
7. Remote access — optional relay, pairing, multi-device, SDKs. ❌ not implemented
8. Advanced communications — SIP, recording providers, GSM↔SIP research. ❌ not implemented
9. Release prep — review, tests, docs, CI, APK. ⏳ in progress

## 9. Definition of done

A feature is done only when it is implemented, compiles, handles permissions and
unsupported states, handles errors, has security controls, has tests, is
documented, and never returns fake success. A screen alone is not a feature; a
fake telephony adapter is not SMS support.
