# Security

OpenSIM Gateway handles private communications. Treat it as security-sensitive
software and treat the phone as the trust boundary.

## Reporting a vulnerability

Do not open a public issue. Send a private report to the maintainer account on
GitHub (security advisory) with:

- affected version/commit,
- a minimal reproduction,
- impact assessment (what an attacker gains),
- suggested fix if you have one.

You will get an acknowledgement as soon as reasonably possible. Please allow time
for a fix before disclosure.

## Threat model

| Asset | Threat | Mitigation |
| --- | --- | --- |
| Message bodies | LAN attacker reading the API | API keys/sessions, loopback default, no body in events |
| API keys | theft from storage | SHA-256 digest only, scoped, expiring, revocable, rate limited |
| Admin password | offline cracking | PBKDF2-HMAC-SHA256, 210k iterations, per-account salt |
| Webhook secret | exfiltration | Android Keystore AES-GCM, never returned by the API |
| Web sessions | CSRF | HttpOnly + SameSite=Strict cookie plus `X-OSG-CSRF` header |
| Outbound webhook | SSRF into LAN | https required, loopback/private/link-local blocked |
| Logs | leaking numbers/OTPs | `Redactor` masks numbers, tokens and codes |
| Backups | cloud extraction | database and secret prefs excluded from backup rules |
| Remote call control | abuse | disabled by default; requires the `calls:control` scope |
| Recordings | covert capture | never implemented without an explicit, visible provider |

## Hard rules

1. No default password. The administrator is created during onboarding.
2. No anonymous endpoints except `GET /api/v1/health` and `GET /api/v1/device/version`.
3. No plaintext API key storage and no way to re-display a key.
4. Webhooks must be https and are HMAC signed; signatures cover `timestamp.body`.
5. State-changing API calls require a scope **and** (for sessions) a CSRF token.
6. Emergency numbers are rejected by the call API.
7. Message bodies, OTP codes and recordings never appear in logs or events.
8. Sensitive tables are excluded from Android cloud backup.

## Hardening tips for operators

- Keep the server on loopback unless you truly need LAN access.
- Grant the narrowest scopes that work; separate keys per integration.
- Set expiries on keys used by scripts.
- Rotate the administrator password if a device is lost.
- Use HTTPS placement (a reverse proxy you control) if you expose the LAN address
  beyond a trusted network. Never port-forward the phone to the internet.
