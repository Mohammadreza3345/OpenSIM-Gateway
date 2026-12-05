# Capabilities

Status vocabulary: **implemented** (code exists), **build-verified** (compiles),
**unit-tested**, **device-tested** (run on a physical phone), **experimental**,
**unsupported** (Android does not allow it), **not implemented**.

Nothing below is marked device-tested: no physical device was available while
this build was produced.

## Messaging

| Capability | Status | Notes |
| --- | --- | --- |
| Send SMS via SmsManager | implemented, build-verified | respects per-SIM subscription ids |
| Multipart / Unicode SMS | implemented, build-verified | segmentation via `SmsManager.divideMessage` |
| Sent / delivered callbacks | implemented, build-verified | distinct states, no fake delivery |
| Receive SMS as default SMS app | implemented, build-verified, not device-tested | needs the platform SMS role |
| Receive SMS without the role | unsupported | Android never delivers `SMS_DELIVER` |
| Conversation store | implemented, build-verified | gateway store + provider reads |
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
| Place a cellular call | implemented, build-verified | `ACTION_CALL` + CALL_PHONE |
| Per-SIM call placement | partial | only when a matching PhoneAccount exists |
| Answer / reject / hang up / hold / DTMF | unsupported in this build | requires default dialer + `InCallService` |
| Incoming-call UI | not implemented | same reason as above |
| Call history from gateway | partial | table exists; population requires the dialer work |
| Emergency call handling | deliberately untouched | remote clients can never dial emergency numbers |
| Call recording (two-sided cellular) | unsupported | public Android APIs do not provide it |

## Gateway

| Capability | Status | Notes |
| --- | --- | --- |
| Embedded HTTP server | implemented, build-verified | NanoHTTPD, loopback by default |
| REST API v1 | implemented, build-verified | 49 routes across 12 groups |
| WebSocket events | implemented, build-verified | authenticated handshake |
| Webhooks (HMAC + retries) | implemented, build-verified | SSRF validation, attempt log |
| Web panel in APK | implemented, build-verified | no CDN, no external hosting |
| API keys with scopes | implemented, unit-tested | digest-only storage, revocation |
| CSRF / session auth | implemented | SameSite=Strict + `X-OSG-CSRF` |
| Background service | implemented, build-verified, not device-tested | `dataSync` type, START_STICKY |
| Boot recovery | implemented, best effort | may be refused by the OS/vendor |
| Remote relay | not implemented | no relay component in this build |
| SDKs (Python/JS/PHP) | not implemented | use the REST API directly |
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
| Contacts screen, analytics screen, recordings screen, backup UI | not implemented |
