# OpenSIM Gateway

**Your phone, your communication server.**

OpenSIM Gateway turns an ordinary Android phone with physical SIM cards into a
self-hosted SMS gateway with a REST API, WebSocket events, signed webhooks and an
embedded web panel. It needs no account, no subscription, no cloud, no Firebase
and no root for its core features.

> **Honest status:** this repository is an early, buildable implementation that
> has **not yet run on a physical phone**. Read [`BUILD_STATUS.md`](BUILD_STATUS.md),
> [`CAPABILITIES.md`](CAPABILITIES.md) and [`TEST_REPORT.md`](TEST_REPORT.md)
> before relying on it, and [`FEATURE_MATRIX.md`](FEATURE_MATRIX.md) for the
> per-feature classification. Features that Android does not actually allow are
> reported as unsupported in the app and the API — never simulated.
>
> Clients: [`sdk/`](sdk) (Python, JavaScript, PHP) and
> [`integrations/n8n`](integrations/n8n). Security posture:
> [`SECURITY_AUDIT.md`](SECURITY_AUDIT.md). Before distributing a build:
> [`RELEASE_CHECKLIST.md`](RELEASE_CHECKLIST.md). Installation and TLS setup:
> [`INSTALLATION_GUIDE.md`](INSTALLATION_GUIDE.md). Permission surface:
> [`PERMISSION_AUDIT.md`](PERMISSION_AUDIT.md).

## Download

| File | Status |
| --- | --- |
| `OpenSIM-Gateway-v0.1.0-alpha-debug.apk` | Test build signed with the Android **debug** key. Installable; `debuggable`, so do not use it with real data. |
| `OpenSIM-Gateway-v0.1.0-alpha-release.apk` | **Not published.** The release variant is built unsigned until the repository owner approves a signing configuration; an unsigned APK is not installable. |
| `SHA256SUMS.txt` | Checksums for the files above. Verify with `sha256sum -c SHA256SUMS.txt`. |

There are no GitHub Releases yet. CI uploads the debug APK and checksums as
workflow artifacts; a tag (`v*`) creates a **draft** release that a human must
review and publish. See [`RELEASE_NOTES.md`](RELEASE_NOTES.md) and
[`INSTALLATION_GUIDE.md`](INSTALLATION_GUIDE.md).

---

## What works today

| Area | State |
| --- | --- |
| Native Android app (Kotlin, Compose, Material 3) | Implemented, builds |
| SMS send queue with explicit lifecycle states | Implemented |
| Idempotency keys, retries with backoff, hourly/daily limits | Implemented |
| Embedded HTTP server (loopback by default) | Implemented |
| HTTPS for LAN access with an owner-supplied certificate | Implemented — plaintext LAN refused by default |
| Sandbox Mode (synthetic SMS/calls, no SIM or permissions needed) | Implemented |
| REST API `/api/v1` with Bearer API keys and scopes | Implemented |
| Web panel packaged inside the APK (no CDN) | Implemented |
| WebSocket event stream | Implemented |
| HMAC-signed webhooks with retries | Implemented |
| Room database with migrations framework | Implemented |
| Dual-SIM selection per request/send | Implemented |
| English + Persian UI | Implemented |
| Default-SMS-app message receiver | Implemented (needs the role) |
| Default dialer / InCallService controls | Implemented (needs the dialer role) — code-complete, device-unverified |
| MMS send/receive | **Not implemented** — reports unsupported |
| Cellular call recording | **Not possible via public APIs** — reports unsupported |
| SIP / VoIP client | **Not bundled** — reports unsupported |
| GSM→SIP bridge | **Experimental, not implemented** |

## Architecture at a glance

```
app/           Compose UI, onboarding, foreground service, Android adapters
core/common    Results, ids, redaction, clocks
core/models    Domain models and message lifecycle
core/database  Room entities, DAOs, migrations
core/security  Keystore secrets, PBKDF2, API key digests, scopes
telephony      SmsManager, SIM inventory, SMS provider reads, roles
gateway        Transport-neutral API, queue state machine, webhooks, server
```

The gateway module contains the protocol and business logic and depends only on
ports (`SmsTransport`, `CallTransport`, `ContactsPort`, `DeviceInfoPort`, …).
The app module binds those ports to real Android services; unit tests bind them
to fakes. Production code never uses a fake telephony adapter.

## Build

Requirements: JDK 17, Android SDK with platform 35 and build-tools 35.0.0.

```bash
# one-time: point Gradle at your SDK
echo "sdk.dir=$HOME/Android/sdk" > local.properties

./gradlew :app:assembleDebug
# output: app/build/outputs/apk/debug/app-debug.apk
```

Install on a device:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Run the checks used in CI:

```bash
./gradlew testDebugUnitTest
./gradlew :app:lintDebug
```

### Signed release build

```bash
keytool -genkeypair -v -keystore release.jks -alias opensim \
  -keyalg RSA -keysize 4096 -validity 10000
```

Add the four signing values to `~/.gradle/gradle.properties` (never to the
repository), then:

```bash
./gradlew :app:assembleRelease
./gradlew :app:bundleRelease
```

Signing keys must never be committed; `*.jks` and `keystore.properties` are
already ignored.

## First run

1. Open the app and complete onboarding: permissions, optional default-SMS role,
   administrator password (no default password exists).
2. Go to **Gateway**, keep the loopback default or enable local network access,
   and press **Start server**.
3. Open `http://127.0.0.1:8443/` on the phone (or the LAN address) and sign in
   with the administrator password.
4. Create an API key under **API keys**. The plaintext key is shown exactly once.
5. Send the first SMS:

```bash
curl -sS -X POST http://127.0.0.1:8443/api/v1/sms/send \
  -H "Authorization: Bearer osg_xxxxxx_yyyy" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: demo-1" \
  -d '{"to":"+15551234567","message":"Hello from OpenSIM Gateway"}'
```

Response (`202 Accepted`):

```json
{"success":true,"data":{"id":"sms_...","status":"QUEUED","segments":1}}
```

`QUEUED` means the device accepted the job. `SENT` and `DELIVERED` only appear
after the platform sent/delivery callbacks, and `SEND_OUTCOME_UNKNOWN` means the
radio may or may not have transmitted — that state is never retried automatically.

## Security model (summary)

- No default administrator password; PBKDF2-HMAC-SHA256 with per-account salt.
- API keys stored as SHA-256 digests only, with scopes, optional expiry and
  revocation; per-key rate limiting.
- Web panel sessions are HttpOnly + SameSite=Strict cookies; state-changing
  requests additionally require the `X-OSG-CSRF` header.
- The server binds to `127.0.0.1` unless the owner explicitly enables LAN access.
- Webhook URLs are validated against SSRF targets and signed with
  `X-OSG-Signature: t=<unix>,v1=<hmac-sha256(t.body)>`.
- Logs and audit records redact numbers, bearer tokens and message bodies.

See [`SECURITY.md`](SECURITY.md) and [`PRIVACY.md`](PRIVACY.md).

## Android limitations this project does not hide

- Third-party apps cannot capture both sides of a cellular call. The app shows
  "Not supported on this device" instead of pretending.
- In-call control (answer/reject/hold/resume/DTMF) requires being the default
  dialer with a registered `InCallService`. This build implements it and answers
  `501 capability_unsupported` when the role is not held, but it has not been run
  on a physical phone yet (see `REAL_DEVICE_TEST_PLAN.md`).
- MMS requires carrier APN cooperation and platform APIs that are not wired up.
- RCS is not supported and is not advertised.
- Google Play restricts SMS and call-log permissions; distributing the APK from
  GitHub is the supported route.

## Contributing

Read [`CONTRIBUTING.md`](CONTRIBUTING.md) and [`AGENTS.md`](AGENTS.md). Security
issues: see [`SECURITY.md`](SECURITY.md) — please do not open a public issue.

## License

GNU General Public License v3.0. See [`LICENSE`](LICENSE).
Third-party notices are listed in [`NOTICE.md`](NOTICE.md).
