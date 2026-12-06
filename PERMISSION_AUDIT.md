# Permission audit

Scope: every `<uses-permission>` and `<uses-feature>` in
`app/src/main/AndroidManifest.xml` at version `0.1.0-alpha`. Evidence is source
references, not intent. Where a permission is declared but not referenced by code
it is marked **declared only** — this audit does not pretend otherwise.

The app opens, completes onboarding and serves the embedded API, web panel and
Sandbox Mode **without** any of the privacy-sensitive permissions below. Runtime
permissions are requested only when the owner taps *Grant* on the onboarding
screen, and denying or revoking them yields `permission_denied` (HTTP 403) or an
explicit unsupported state — never a crash.

## Messaging

| Permission | Purpose | Related source | Actually used | Required? | Version notes | Privacy |
| --- | --- | --- | --- | --- | --- | --- |
| `SEND_SMS` | Queue and transmit SMS | `telephony/.../SmsSender.kt`, `gateway/.../MessageQueueService.kt`, `AndroidPorts.kt` (`AndroidSmsTransport`) | Yes, checked at enqueue | Optional — Sandbox Mode and the API work without it | Runtime permission, all supported API levels | Full SMS sending ability; users should grant only if they intend real sends |
| `READ_SMS` | Read the platform inbox for the conversations view | `telephony/.../SmsReader.kt`, `AndroidSmsInbox` | Yes, guarded by `canRead()` | Optional | Runtime | Reads all SMS on the device when granted |
| `RECEIVE_SMS` | Receive messages as the default SMS app | `telephony/.../SmsReceivers.kt` (`SmsDeliverReceiver`) | Yes | Only meaningful with the `ROLE_SMS` role | Runtime + broadcast is restricted to the default SMS app | Sees incoming messages |
| `RECEIVE_MMS` | MMS notification permission for the SMS role | Manifest entry for `MmsReceivedReceiver` | Declared only — MMS download is not implemented | Optional | Runtime | Minimal; no MMS content is read |
| `RECEIVE_WAP_PUSH` | Carrier WAP push delivery for MMS notifications | `MmsReceivedReceiver` declaration | Declared only; the broadcast itself is signature-protected | Optional | Signature permission — ordinary apps cannot be granted it | None in practice |

MMS handling logs `mms.not_implemented` and publishes a synthetic notification
event; it never claims to download an MMS.

## Telephony and calls

| Permission | Purpose | Related source | Actually used | Required? | Version notes | Privacy |
| --- | --- | --- | --- | --- | --- | --- |
| `READ_PHONE_STATE` | Enumerate SIMs and call-capable phone accounts | `telephony/.../SimManager.kt`, `AndroidPorts.kt` | Yes, permission-checked before `callCapablePhoneAccounts` | Optional — the capability report says "no SIM" without it | Runtime; `READ_BASIC_PHONE_STATE` split on Android 13+ is not needed for these calls | Reveals SIM/carrier state |
| `READ_PHONE_NUMBERS` | Show the subscriber number for SIM selection | `RoleHelper.permissionsForMessaging` | Declared only — the UI does not display the number | Optional | Runtime | Reads the phone number |
| `CALL_PHONE` | Place a call from the dialer screen or API | `AndroidPorts.kt` (`AndroidCalls.dial`), `RoleHelper.hasCallPhone` | Yes, checked | Optional | Runtime | Can place calls without a confirmation dialog once granted |
| `READ_CALL_LOG` | Call-history display | `RoleHelper` permission list | Declared only — history comes from the app's own `calls` table | Optional | Runtime, restricted on Play | Highly sensitive |
| `WRITE_CALL_LOG` | — | none | **No code reference** | Not required | Restricted permission | Recommend removing in a future release |
| `MANAGE_OWN_CALLS` | Self-managed calls | none | **No code reference** | Not required | Normal permission | Recommend removing; `InCallService` uses the dialer role instead |
| `USE_FULL_SCREEN_INTENT` | Incoming-call notification | `Notifications.kt` (call notification) | Declared; screen-on behaviour depends on the notification channel | Optional | Android 14 restricts the grant to calling/alarm apps | Shows UI over the lock screen |

## Contacts

| Permission | Purpose | Related source | Actually used | Required? | Version notes | Privacy |
| --- | --- | --- | --- | --- | --- | --- |
| `READ_CONTACTS` | Contact list and search | `AndroidPorts.kt` (`AndroidContacts`) | Yes, guarded | Optional | Runtime | Full address book when granted |
| `WRITE_CONTACTS` | Create/delete contacts from the API | `AndroidContacts.upsert/delete` | Yes, guarded | Optional | Runtime | Can modify the address book |

## Service, notifications, network, device

| Permission | Purpose | Related source | Actually used | Required? | Version notes | Privacy |
| --- | --- | --- | --- | --- | --- | --- |
| `FOREGROUND_SERVICE` | Keep the gateway server alive | `GatewayForegroundService.kt` | Yes | Required for the service | API 28+ | Visible notification while running |
| `FOREGROUND_SERVICE_DATA_SYNC` | Foreground service type | same | Yes | Required on API 34+ | API 34+ | None |
| `POST_NOTIFICATIONS` | Service and incoming-message notifications | `Notifications.kt` | Yes | Optional — the app degrades without banners | API 33+ runtime | Notification content can reveal a sender |
| `RECEIVE_BOOT_COMPLETED` | Restore the server after reboot **only if it was enabled** | `BootReceiver.kt` | Yes, reads `server.enabled` | Optional | — | None |
| `WAKE_LOCK` | WorkManager/queue wake-ups | transitively required by WorkManager | Declared only | Optional | — | None |
| `INTERNET` | Embedded server and webhook egress | gateway module | Yes | Required | — | Network access; no telemetry |
| `ACCESS_NETWORK_STATE` | Network type in diagnostics | `AndroidDeviceInfo.snapshot` | Yes | Optional | — | Coarse state only |
| `ACCESS_WIFI_STATE` | — | none | **No code reference** | Not required | — | Safe to remove |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Prompt to exempt the service | diagnostics/settings guidance | Declared; no direct request call in code | Optional | — | None |
| `RECORD_AUDIO` | — | — | **Removed in this release** | No | — | The app has no microphone feature; requesting it would be misleading |

## Features

| Feature | Required? | Effect |
| --- | --- | --- |
| `android.hardware.telephony` | `false` | The app installs on Wi-Fi-only tablets |
| `android.hardware.telephony.messaging` | `false` | Same |

## Denial and revocation

- Every capability is re-checked at call time (`ContextCompat.checkSelfPermission`)
  and answers `permission_denied` / HTTP 403 with a message, or reports the
  capability as unsupported.
- `DeviceCapabilities` drives the UI; missing telephony hardware produces
  "no SIM" states instead of exceptions.
- `SandboxCallTransport` and the queue's sandbox path never touch Telecom or
  SmsManager, so Sandbox Mode works with every permission denied.

## Verification

- `aapt2 dump badging app-debug.apk` no longer lists `RECORD_AUDIO` (checked
  after the change).
- `lintDebug`: 0 errors. The remaining warnings are version-update advisories,
  not permission problems.
- Runtime permission behaviour on a physical device is still
  **DEVICE_TEST_REQUIRED** (no device was attached); see `REAL_DEVICE_TEST_PLAN.md`.
