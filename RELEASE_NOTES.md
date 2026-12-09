# OpenSIM Gateway v0.1.0-alpha — Experimental Release

**This is a pre-release alpha for testing, not a production messaging app.** At initial publication, it had
not been validated on physical telephony hardware. A later development debug build
passed initial hardware tests on 2026-12-09; see `TEST_REPORT.md`. The published
APK is not confirmed to contain the fixes from that run. Do not use it as your primary
SMS or calling application, and do not put real conversations or a primary SIM you
depend on behind it.

- Release page: <https://github.com/Mohammadreza3345/OpenSIM-Gateway/releases/tag/v0.1.0-alpha>
- Version: `0.1.0-alpha` (`versionCode 1`)
- Package: `com.opensim.gateway.debug` (this release ships the debug variant)
- APK: `OpenSIM-Gateway-v0.1.0-alpha-debug.apk`
- SHA-256: `99ab865f15478f95d3f60b943830dcc75986d41db1bac5cdc1979447370a62e3`

## Supported Android versions

- **Android 10 (API 29) or newer.** `minSdk 29`, `targetSdk 35`, compiled against API 35.
- Real SMS and calls need a device with a SIM and telephony hardware.
- Any **Wi-Fi-only tablet** can run the app in Sandbox Mode without a SIM, without
  SMS call permission and without any default-app role.

## What works in this build

| Area | State |
| --- | --- |
| Native Android app (Kotlin, Compose, Material 3) | Implemented, builds |
| SMS send queue with explicit lifecycle states | Implemented, unit-tested |
| Idempotency keys, retries with backoff, hourly/daily limits | Implemented, unit-tested |
| Embedded HTTP server (loopback by default) | Implemented, socket-tested |
| HTTPS for LAN access with an owner-supplied PKCS#12 | Implemented, socket-tested |
| REST API `/api/v1` with Bearer API keys and 14 scopes | Implemented, socket-tested |
| Web panel packaged inside the APK (no CDN) | Implemented |
| WebSocket event stream | Implemented, socket-tested |
| HMAC-signed webhooks with retries | Implemented, unit-tested |
| Room database with a migration framework | Implemented, migration test compiled |
| Dual-SIM selection per request | Implemented, device-unverified |
| English + Persian UI | Implemented |
| Default-SMS-app receiver | Implemented (needs the role) |
| Default-dialer / InCallService controls | Implemented (needs the role), device-unverified |
| Sanitized diagnostics export | Implemented |

## Sandbox Mode

Sandbox Mode records `SANDBOXED` messages and `SANDBOX` call rows without touching
the radio, `SmsManager` or Telecom. It exists so the API, web panel, queue and
scopes can be exercised safely:

- Works on a Wi-Fi-only tablet with no SIM, no SMS permission and no default-app role.
- No SMS is sent and no call is placed; nothing reaches the carrier.
- A persistent banner is shown on every screen, and API responses carry `"sandbox": true`.
- Synthetic rows can never be retried into the real queue.
- Recommended for every first-run test on hardware you care about.

## Wi-Fi-only tablet compatibility

The app opens, onboards, starts the embedded server and accepts API/panel traffic on
a tablet with no telephony at all. Permission prompts are skippable, and the server
does not require SMS, contacts, microphone or dialer access to start. Only a real
send requires telephony.

## Local HTTP server and secure TLS LAN access

- The server binds to `127.0.0.1` by default and is only reachable from the device.
- Local-network access is opt-in and requires a certificate: import an
  owner-supplied PKCS#12 bundle in **Settings**. The password is stored through the
  Android Keystore; no certificate, key or CA private key ships inside the APK.
- The SHA-256 fingerprint is shown in Settings, Diagnostics and `GET /device/status`.
- Plaintext LAN binding is refused by default (`tls_required`, HTTP 409). The
  override is app-only, so a leaked settings API key cannot disable TLS remotely.
- Expired certificates, a wrong password or a key store without a private key are
  reported as problems, never as success.
- Once TLS is enabled the server sets HSTS and the web panel requires a secure
  origin, so the log-in form is not usable over cleartext.

## Permissions and roles

- **Optional:** SMS send/receive, phone state, call log and contacts. Every prompt is
  skippable and the app explains what breaks if you skip it.
- **SMS:** sending uses `SmsManager` and needs `SEND_SMS`; receiving needs `RECEIVE_SMS`
  and, for the inbox, the **default SMS app role** (`READ_SMS`, `RECEIVE_MMS`).
- **Dialer:** call control (answer/reject/hold/DTMF) requires the **default dialer
  role** plus an `InCallService`. This build is code-complete but unverified on hardware.
- `RECORD_AUDIO` was removed in this version; see [`PERMISSION_AUDIT.md`](PERMISSION_AUDIT.md).
- Google Play restricts SMS and call-log permissions. The supported distribution path
  is installing the APK from GitHub, not the Play Store.

## Security posture

- No default administrator password; PBKDF2-HMAC-SHA256 with a per-account salt.
- API keys are stored only as SHA-256 digests, with scopes, expiry, revocation and
  per-key rate limits.
- Web panel sessions use an `HttpOnly; SameSite=Strict` cookie plus a CSRF header
  for every mutation.
- Logs, audit rows and the diagnostics export redact numbers, message bodies,
  contacts, keys, webhook URLs and TLS passwords.
- Webhook URLs are validated against SSRF, and deliveries are HMAC-signed.

## Known security limitations

- **This APK is a debug build** signed with the public Android debug key. It is
  `debuggable`, so anyone with the unlocked device can read its private data with
  `run-as`. There is **no signed production APK in this release**; the automated
  release workflow still refuses to build without production signing credentials,
  and none were supplied.
- The Room database is **not encrypted at rest**; encrypted backups are, but the live
  database is protected only by Android app sandboxing. SQLCipher was reviewed but is
  not implemented.
- TLS protects the local network only. Certificate pinning by clients is manual.
- LAN exposure is only as strong as the administrator password and API-key hygiene.
- No audit of the app has been performed by an independent third party.

## Hardware validation status

The following items were unverified at initial publication. A subsequent development
build successfully exercised real SMS sending/delivery, queued cancellation, outgoing
call control and the loopback API/web panel on a Samsung Galaxy A52s 5G (Android 14).
See `TEST_REPORT.md` for the exact scope and remaining tests. The list below is retained
as historical release context, not a claim that no hardware testing has occurred:

- Executing the Room migration test (it is compiled but never run — no emulator here).
- TLS/Conscrypt behaviour on Android.
- Real SMS send/delivery, dual-SIM routing and inbox sync.
- Real call control through `InCallService`.
- Foreground-service survival under Doze and battery savers.
- Android Keystore round-trips for webhook and TLS secrets on hardware.

`REAL_DEVICE_TEST_PLAN.md` lists the exact steps and failure signatures for a tester.

## Unsupported features (reported, never simulated)

- **MMS send/receive** — requires carrier APN cooperation; returns `capability_unsupported` / 501.
- **SIP and VoIP media** — no SIP stack, no RTP, no media relay is bundled.
- **Cellular call recording** — not possible with public Android APIs; the app says so.
- **GSM-to-SIP bridging** — not implemented; no audio path exists between the modem and an IP endpoint.

RCS is also unsupported and not advertised.

## Installation

1. Download `OpenSIM-Gateway-v0.1.0-alpha-debug.apk` and `SHA256SUMS.txt`.
2. Verify: `sha256sum -c SHA256SUMS.txt` (macOS: `shasum -a 256 -c SHA256SUMS.txt`).
3. `adb install -r OpenSIM-Gateway-v0.1.0-alpha-debug.apk`, or allow "install unknown
   apps" for your file manager and open the file.
4. Finish onboarding, then turn on **Sandbox Mode** before testing anything else.

Full steps, TLS import, troubleshooting and uninstall: [`INSTALLATION_GUIDE.md`](INSTALLATION_GUIDE.md).

## Verification performed for this build

- `:app:assembleDebug`, `testDebugUnitTest`, `:app:lintDebug`, `:app:assembleRelease` — all pass.
- Unit tests: **111 tests in 11 suites, 0 failures** (gateway and core modules).
- Lint: **0 errors, 73 warnings** (all dependency version advisories).
- `apksigner verify`: valid **v2** signature, `C=US, O=Android, CN=Android Debug`,
  certificate SHA-256 `e54382e4…24ff08ce`. Installable.
- The release APK builds **unsigned** (`app-release-unsigned.apk`) and is deliberately
  **not** attached, because an unsigned APK is not installable.
- SDK contract tests (Python and JavaScript) pass against local mocks; they were
  **not** run against a live gateway.

## Feedback

Bugs and testing reports: <https://github.com/Mohammadreza3345/OpenSIM-Gateway/issues>
(redact numbers and message bodies). Security issues: see [`SECURITY.md`](SECURITY.md) —
please do not open a public issue.
