# Capabilities

Status vocabulary: **implemented** (code exists), **build-verified** (compiles),
**unit-tested**, **device-tested** (run on a physical phone), **experimental**,
**unsupported** (Android does not allow it), **not implemented**.

The first physical-device run happened on **2026-12-09** (Samsung SM-A528B,
Android 14). It covered install, roles, the gateway over loopback, sending and
cancelling SMS, and outgoing call control. Rows below say "device-tested" only
where that run observed the behaviour; the exact list is in `BUILD_STATUS.md`.
"unit-tested" means covered by the JVM suite (`TEST_REPORT.md`). See
`FEATURE_MATRIX.md` for the per-feature classification.

## Messaging

| Capability | Status | Notes |
| --- | --- | --- |
| Send SMS via SmsManager | implemented, device-tested | per-SIM subscription ids; real delivery observed on a phone |
| Multipart / Unicode SMS | implemented, build-verified | segmentation via `SmsManager.divideMessage` |
| Sent / delivered callbacks | implemented, device-tested | distinct states, `sent_at` and `delivered_at` both kept after a delivery update |
| Receive SMS as default SMS app | implemented, build-verified, not device-tested | needs the platform SMS role |
| Receive SMS without the role | unsupported | Android never delivers `SMS_DELIVER` |
| Conversation store | implemented, build-verified | gateway store + provider reads |
| Cancel a queued message | implemented, device-tested | queued SMS went `CANCELLED` and never arrived |
| Scheduling | implemented, build-verified | released by the queue tick |
| Idempotency keys | implemented, unit-tested | duplicate keys return the original job |
| Hourly / daily limits | implemented | configurable in the DB/settings API |
| Opt-out list | implemented | blocks enqueue |
| MMS send / receive | not implemented | receiver records the event only |
| RCS | unsupported | never advertised |
| Local reactions | not implemented | standard SMS has no reaction channel |

## Calls

| Capability | Status | Notes |
| --- | --- | --- |
| Place a cellular call | implemented, device-tested | `TelecomManager.placeCall` as default dialer, else `ACTION_CALL` + CALL_PHONE |
| Per-SIM call placement | implemented, device-tested on one SIM | needs a matching PhoneAccount plus READ_PHONE_STATE; the account is now resolved up front so the call does not stall in `SELECTING_ACCOUNT` |
| Answer / reject / hang up / hold / resume / DTMF | implemented, hold/resume/DTMF/hangup device-tested on outgoing calls | real `InCallService` + `CallRegistry`; `501 capability_unsupported` when the dialer role is not held. Answer and reject on incoming calls are not yet exercised |
| Default dialer role | implemented, device-tested | needs a data-less `ACTION_DIAL` intent filter or RoleManager refuses to qualify the app |
| Incoming-call UI | implemented, build-verified, not device-tested | `InCallActivity` + full-screen-intent notification |
| Call history from gateway | implemented, device-tested | recorded by the call flow; `/calls/history`, `/calls/missed`, notes; ends up `ENDED` with `ended_at` and duration |
| Emergency call handling | deliberately untouched | remote clients can never dial emergency numbers |
| Call recording (two-sided cellular) | unsupported | public Android APIs do not provide it |

## Gateway

| Capability | Status | Notes |
| --- | --- | --- |
| Embedded HTTP server | implemented, build-verified | NanoHTTPD, loopback by default |
| REST API v1 | implemented, build-verified | 65 documented paths; 50 API + 19 admin handlers |
| WebSocket events | implemented, build-verified | authenticated handshake, per-scope event filtering |
| Webhooks (HMAC + retries) | implemented, unit-tested | signed deliveries, replay window, SSRF validation, attempt log |
| Origin / rebinding guard | implemented, unit-tested | cross-site and `null` origins and foreign `Host` headers rejected |
| Encrypted backup | implemented, unit-tested | AES-256-GCM + PBKDF2, secrets excluded |
| Message templates | implemented, unit-tested | schema v2 + `MIGRATION_1_2`, `{{placeholders}}` |
| Automation engine | implemented, build-verified | reply / forward / publish_event, rate limited, run log |
| Device diagnostics | implemented, build-verified | `/device/diagnostics` + screen |
| Web panel in APK | implemented, device-tested | served from the phone over loopback, no CDN |
| API keys with scopes | implemented, unit-tested | digest-only storage, revocation |
| CSRF / session auth | implemented | SameSite=Strict + `X-OSG-CSRF` |
| Background service | implemented, build-verified, not device-tested | `dataSync` type, START_STICKY |
| Boot recovery | implemented, best effort | may be refused by the OS/vendor |
| Remote relay | not implemented | no relay component in this build |
| SDKs (Python/JS/PHP) | implemented, syntax-checked | `sdk/` — clients plus webhook verifiers; n8n node in `integrations/n8n` |
| SIP / VoIP | not bundled | reported unsupported |
| GSM→SIP bridge | not implemented | requires platform audio access that does not exist |

## UI

| Capability | Status |
| --- | --- |
| Compose + Material 3, light/dark/system theme | implemented, build-verified |
| Onboarding, permissions, roles, password setup | implemented, build-verified |
| Home dashboard, messages, dialer, gateway, settings | implemented, build-verified |
| English + Persian (RTL) resources | implemented |
| In-app language switch | system language, plus per-app settings on Android 13+ |
| TalkBack labels | partial — icons carry content descriptions, further review pending |
| Contacts screen | implemented, build-verified | read-only list over `contacts:read` |
| Analytics screen | implemented, build-verified | `/statistics/*` |
| Diagnostics screen | implemented, build-verified | service, queue, storage, permissions |
| In-call screen | implemented, build-verified, not device-tested | needs the dialer role |
| Recordings screen, backup UI | not implemented | API only |
