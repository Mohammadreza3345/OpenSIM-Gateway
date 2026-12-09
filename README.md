# OpenSIM Gateway

**Your phone, your communication server.**

OpenSIM Gateway turns an ordinary Android phone with physical SIM cards into a
self-hosted SMS gateway with a REST API, WebSocket events, signed webhooks and an
embedded web panel. It needs no account, no subscription, no cloud, no Firebase
and no root for its core features.

> **Honest status:** this project is an experimental alpha with a **successful initial
> physical-device test** on 2026-12-09 (Samsung Galaxy A52s 5G, Android 14).
> The test covered installation, loopback API and web panel, real SMS delivery,
> queued SMS cancellation and outgoing call control. Full hardware qualification
> and independent security review are still pending. Read [`BUILD_STATUS.md`](BUILD_STATUS.md),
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

## Download APK

**[Download OpenSIM Gateway v0.1.0-alpha →](https://github.com/Mohammadreza3345/OpenSIM-Gateway/releases/tag/v0.1.0-alpha)**

This is the first **experimental alpha pre-release**. It is signed with the Android
**debug** key and is `debuggable`. The subsequent 2026-12-09 device run
used a development debug build with fixes; the published APK is not confirmed
to contain those fixes. **Do not use it as your primary messaging or calling application.**

| File | Status |
| --- | --- |
| `OpenSIM-Gateway-v0.1.0-alpha-debug.apk` | Test build, signed with the Android debug key, installable. 60,250,988 bytes. |
| `SHA256SUMS.txt` | SHA-256 checksum for the APK. |
| `RELEASE_NOTES.md`, `INSTALLATION_GUIDE.md` | Attached to the release and in this repository. |
| `…-release.apk` | **Not published.** The release variant is built unsigned until the owner approves production signing; an unsigned APK is not installable. |

### Install

- **Minimum Android version: Android 10 (API 29).** `targetSdk 35`.
- Real SMS/calls need a phone with a SIM; a Wi-Fi-only tablet works in Sandbox Mode.
- Download the APK on the device, allow "install unknown apps" for your file
  manager, and open the file — or install over USB:

```bash
adb install -r OpenSIM-Gateway-v0.1.0-alpha-debug.apk
```

On first launch, complete onboarding and turn on **Sandbox Mode** in Settings.
Sandbox Mode records synthetic messages and calls without a SIM, SMS permission or
any default-app role, so it is the safe way to try the API and web panel.

### Verify the download

```bash
shasum -a 256 -c SHA256SUMS.txt      # macOS
sha256sum -c SHA256SUMS.txt        # Linux
```

The APK must report:

```
99ab865f15478f95d3f60b943830dcc75986d41db1bac5cdc1979447370a62e3
```

### Known limitations

- Initial physical-device validation succeeded on one phone. Incoming calls, SMS reception, LAN/TLS, Keystore behaviour, background survival, backup and migration still need hardware testing.
- MMS, SIP/VoIP media, cellular call recording and GSM→SIP bridging are unsupported and reported as such.
- The debug APK exposes its data to anyone with `run-as` access to the unlocked device.
- The database is not encrypted at rest (encrypted backups are).
- See [`RELEASE_NOTES.md`](RELEASE_NOTES.md) for the full list.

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
| Default dialer / InCallService controls | Outgoing dial, hold, resume, DTMF and hangup tested on hardware; incoming answer/reject pending |
| MMS send/receive | **Not implemented** — reports unsupported |
| Cellular call recording | **Not possible via public APIs** — reports unsupported |
| SIP / VoIP client | **Not bundled** — reports unsupported |
| GSM→SIP bridge | **Experimental, not implemented** |

## Initial physical-device validation

On 2026-12-09, a development debug build was tested on a Samsung Galaxy A52s 5G
(SM-A528B, Android 14, two SIMs). The documented results include:

- Installation and relaunch without a recorded crash.
- Loopback REST API and bundled web panel responding successfully; unauthenticated and insufficient-scope requests rejected.
- Three real SMS messages sent and delivered, plus successful cancellation of a queued SMS.
- Real outgoing call placement, hold, resume, DTMF, hangup and call-history updates.
- Remote emergency-number dialing correctly refused in the tested case.
- Build, lint and unit-test checks passed after fixes.

See [BUILD_STATUS.md](BUILD_STATUS.md), [TEST_REPORT.md](TEST_REPORT.md#6-first-physical-device-run--2026-12-09)
and [REAL_DEVICE_TEST_PLAN.md](REAL_DEVICE_TEST_PLAN.md) for scope and remaining checks.
This is an initial validation milestone, not production certification or a complete security audit.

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
  `501 capability_unsupported` when the role is not held, and outgoing call controls were tested on a physical phone. Incoming answer/reject
  and locked-screen notification remain unverified (see `REAL_DEVICE_TEST_PLAN.md`).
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
