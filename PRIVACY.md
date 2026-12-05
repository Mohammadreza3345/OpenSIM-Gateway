# Privacy

OpenSIM Gateway is self-hosted software, not a service. There is no company
behind it, no account, no analytics and no server operated by the project.

## What leaves your phone

Only what you configure:

1. **SMS you send through the API or the app** — transmitted by your carrier,
   exactly like an SMS you type by hand.
2. **Webhook deliveries** — only to URLs you add yourself, containing the event
   payload you subscribed to.
3. **Nothing else.** No telemetry, no crash reporting, no Firebase, no ads, no
   remote configuration, no update check.

The app contains no third-party analytics or advertising SDKs.

## What is stored on the phone

| Data | Where | Notes |
| --- | --- | --- |
| Administrator password | Room | PBKDF2-HMAC-SHA256, per-account salt, never plaintext |
| API keys | Room | SHA-256 digest only; plaintext shown once at creation |
| Session tokens | Memory | Lost on process death; 12-hour expiry |
| Webhook signing secrets | Android Keystore | Encrypted at rest |
| Message queue and history | Room | Deletable at any time |
| Audit log | Room | Redacted before writing |

Message bodies are stored so the queue and the panel can work. They are not
logged. Log lines and audit records pass through `Redactor`, which masks phone
numbers, bearer tokens, API keys and OTP-like digits.

## Network exposure

- The embedded server binds to `127.0.0.1` by default.
- Enabling LAN access is an explicit action by the owner, and it is off after a
  fresh install.
- The API is never exposed to the public internet by the app itself. If you
  forward a port or put it behind a tunnel, that is your decision and your
  responsibility — put TLS and authentication in front of it.
- `GET /device/version` is unauthenticated by design (app version, Android
  version, model). It reveals no message, contact or credential data.

## Permissions

| Permission | Why |
| --- | --- |
| `SEND_SMS` | Send messages requested through the API |
| `READ_SMS` / `RECEIVE_SMS` | Read the inbox and receive messages as the default SMS app |
| `CALL_PHONE` | Place a call when asked |
| `READ_PHONE_STATE` | Enumerate SIM slots and subscription ids |
| `READ_CALL_LOG` | Call history, when granted |
| `POST_NOTIFICATIONS` | Foreground service notification |
| `FOREGROUND_SERVICE` / `_DATA_SYNC` | Keep the gateway alive while enabled |

Nothing is requested that the feature set does not use, and every permission is
optional in the sense that the app reports the corresponding capability as
unavailable instead of crashing.

## Deleting your data

Uninstalling the app removes the database, the Keystore entries and all
settings. There is no copy anywhere else.

## Children

This is infrastructure software; it is not directed at children and collects no
personal data.

## Changes

Material changes to this document will be noted in [`CHANGELOG.md`](CHANGELOG.md).
