# OpenSIM Gateway 0.1.0-alpha

Local-first SMS and call gateway for Android. This is an **alpha** build: the
embedded server and API are heavily tested, but nothing has been validated on
physical telephony hardware yet.

## Highlights

### HTTPS for local-network access

- Owner-supplied PKCS#12 certificate, imported in Settings; the key-store
  password goes to the Android Keystore.
- SHA-256 fingerprint in Settings, Diagnostics and `GET /device/status`.
- Plaintext LAN binding is refused by default; the override is app-only so a
  settings API key cannot disable TLS.
- Expired/missing/wrong-password certificates are reported as problems, never as
  success.

### Sandbox Mode

- Records `SANDBOXED` messages and `SANDBOX` call records without touching the
  radio or Telecom.
- Works on Wi-Fi-only tablets, without a SIM, SMS permission or default-app roles.
- Persistent banner on every screen; API responses carry `"sandbox": true`.
- Synthetic rows can never be retried into the real queue.

### Security

- Removed the unused `RECORD_AUDIO` permission (see `PERMISSION_AUDIT.md`).
- Per-client send throttle on top of authentication limits.
- Sanitized diagnostics export with no message text, numbers, contacts, keys or
  webhook URLs.
- TLS regression tests: HTTPS succeeds with the configured certificate, an
  untrusted client fails the handshake, and cleartext HTTP gets no HTTP response.

### Release engineering

- Conditional, out-of-repository release signing.
- CI verifies APK signatures and publishes SHA-256 checksums.
- Tag-triggered workflow creates a **draft** release only.
- Version is `0.1.0-alpha` (`versionCode 1`), package `com.opensim.gateway`
  (`com.opensim.gateway.debug` for debug builds).

## Installation

`OpenSIM-Gateway-v0.1.0-alpha-debug.apk` is signed with the Android debug key and
is for testing only. There is **no signed production APK in this release**: the
repository owner has not approved a signing configuration. See
`INSTALLATION_GUIDE.md`.

## Known limitations

- No physical-device telephony validation (`DEVICE_TEST_REQUIRED`).
- MMS, SIP/VoIP media, cellular call recording and GSM→SIP bridging are
  unsupported and reported as such.
- The Room migration test exists but has not been executed (no emulator/device).
- SDK runtime tests against a live gateway are blocked on this machine (Node is
  broken, PHP is not installed); only syntax validation was possible.
- The database itself is not encrypted at rest; backups are AES-GCM encrypted.
