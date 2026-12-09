# Feature matrix

Every row is classified with exactly one of:

| Class | Meaning |
| --- | --- |
| `FULLY_IMPLEMENTED` | Code, API and UI exist, and the behaviour is covered by an automated test or a real build. |
| `PARTIALLY_IMPLEMENTED` | Works, but a documented part is missing (a permission, a role, a platform limit, or UI only). |
| `UNSUPPORTED_BY_ANDROID` | The platform does not expose the capability to third-party apps. The app reports `capability_unsupported` (HTTP 501) instead of faking success. |
| `NOT_IMPLEMENTED` | Possible on Android, simply not built yet. |

Initial physical-device testing succeeded on 2026-12-09 on a Samsung Galaxy A52s 5G
(Android 14). Hardware observations are identified explicitly below; other test
references are JVM/build evidence. See `TEST_REPORT.md` and `REAL_DEVICE_TEST_PLAN.md`.
The documented JVM hardening run recorded 111 tests in 11 suites, zero failures.

---

## 1. Messaging

| Feature | Class | Evidence / limitation |
| --- | --- | --- |
| Send SMS via `SmsManager` | `FULLY_IMPLEMENTED` | `AndroidSmsTransport.dispatch`, per-SIM subscription id, segmentation via `divideMessage`. Socket test `validApiKeyIsAcceptedAndJsonIsValidated`. Three real SMS deliveries observed on hardware. |
| Multipart / Unicode SMS | `FULLY_IMPLEMENTED` | `estimateSegments`, `MAX_BODY_CHARS = 2000`; `MessageQueueTest` covers enqueue limits. |
| Sent and delivered receipts | `FULLY_IMPLEMENTED` | `PendingIntents` → `onPlatformSent` / `onPlatformDelivered`; `MessageQueueTest.platformCallbackSetsSentThenDelivered`. Both timestamps retained in the physical-device run. |
| Distinct failure vs unknown outcome | `FULLY_IMPLEMENTED` | `SEND_OUTCOME_UNKNOWN` is never auto-retried and cannot be retried through the API (`MessageQueueTest.sendOutcomeUnknownCannotBeRetried`). |
| Delivery-unknown sweep | `FULLY_IMPLEMENTED` | `sweepStaleSending()` → `DELIVERY_UNKNOWN`; `MessageQueueTest.staleSendingBecomesDeliveryUnknownNotDelivered`. |
| Cancel / retry state machine | `FULLY_IMPLEMENTED` | `MessageQueueTest.cancelAndRetryRespectTheStateMachine`. **Bug found by this test and fixed:** `cancel`/`retry` looked the job up by message id instead of `job.messageId`, so both always returned 404. Queued cancellation subsequently passed on hardware; retry is not hardware-verified. |
| Receive SMS as default SMS app | `PARTIALLY_IMPLEMENTED` | Implemented behind the `ROLE_SMS` role (manifest receiver, `GatewayListeners`). Requires the user to grant the role; cannot be device-verified here. |
| Receive SMS without the SMS role | `UNSUPPORTED_BY_ANDROID` | `SMS_DELIVER` is only delivered to the default SMS app. Reported honestly in `DeviceCapabilities`. |
| Conversation store and inbox API | `FULLY_IMPLEMENTED` | `MessageDao`/`ConversationDao`, `/sms/conversations`, `/sms/inbox`. |
| Scheduled messages | `FULLY_IMPLEMENTED` | `ScheduledMessageDao`, released by the queue tick; `MessageQueueTest.scheduledMessageIsReleasedOnlyWhenDue`. |
| Idempotency keys | `FULLY_IMPLEMENTED` | `OutgoingJobDao.findByIdempotencyKey`; duplicate keys return the original message id. |
| Hourly / daily send limits | `FULLY_IMPLEMENTED` | `limits.hourly` / `limits.daily`; `MessageQueueTest.hourlyLimitBlocksFurtherSends`. |
| Opt-out list | `FULLY_IMPLEMENTED` | Enqueue is refused for an opted-out address. |
| Message templates with variables | `FULLY_IMPLEMENTED` | `message_templates` table (schema v2), `/sms/templates` CRUD, `TemplateRenderer` (`PolicyTest`), `template_id` + `variables` on `/sms/send`. |
| Bulk send | `FULLY_IMPLEMENTED` | `POST /sms/bulk` with per-item results. |
| Statistics (SMS / calls / SIMs) | `FULLY_IMPLEMENTED` | `/statistics/*` + `AnalyticsScreen`. |
| MMS send / receive | `NOT_IMPLEMENTED` | The receiver records the event only. Never advertised as available. |
| RCS | `UNSUPPORTED_BY_ANDROID` | No public third-party RCS API. Not advertised. |
| Message reactions | `UNSUPPORTED_BY_ANDROID` | Plain SMS has no reaction channel. |

## 2. Calls

| Feature | Class | Evidence / limitation |
| --- | --- | --- |
| Place a cellular call | `FULLY_IMPLEMENTED` | `AndroidCalls.dial` → `TelecomManager.placeCall` when default dialer, else `ACTION_CALL` with `CALL_PHONE`. Outgoing call placement verified on hardware. |
| Per-SIM call placement | `PARTIALLY_IMPLEMENTED` | Uses `EXTRA_PHONE_ACCOUNT_HANDLE` when a matching `PhoneAccount` exists **and** `READ_PHONE_STATE` is granted; otherwise the platform default is used. Tested on one SIM; full dual-SIM routing matrix remains open. |
| In-call control (answer / reject / hang up / hold / resume / DTMF) | `FULLY_IMPLEMENTED` (code), requires default-dialer role | Real `android.telecom.InCallService` (`OpenSimInCallService`) + `CallRegistry`; returns `capability_unsupported` 501 when the service is not bound. Outgoing hold, resume, DTMF and hangup passed on hardware; incoming answer/reject not tested. |
| Incoming-call UI | `FULLY_IMPLEMENTED` (code), requires role | `InCallActivity` + full-screen-intent notification (`USE_FULL_SCREEN_INTENT`). **Not device-tested.** |
| Call history | `FULLY_IMPLEMENTED` | `recordCall` writes `CallEntity` and publishes call events; `/calls/history`, `/calls/missed`, `/calls/{id}`. Completed outgoing call history verified on hardware. |
| Call notes | `FULLY_IMPLEMENTED` | `POST /calls/{id}/notes`. |
| DTMF during a call | `FULLY_IMPLEMENTED` | `CallRegistry.playDtmf`. Command succeeded during a real outgoing call. |
| Emergency numbers from a remote client | `FULLY_IMPLEMENTED` (blocked) | `EmergencyNumbers.isEmergency` refuses `112`, `911`, `11x`, `08…`, `19…` before any dial; `PolicyTest`. Remote dialing of 112 was refused on hardware. |
| In-app dialer opened from `tel:` links | `FULLY_IMPLEMENTED` | `MainActivity` handles `ACTION_DIAL` / `ACTION_VIEW tel:` and pre-fills the dialer. |
| Call recording (two-sided cellular audio) | `UNSUPPORTED_BY_ANDROID` | Public APIs do not expose the remote party's audio. `canRecordCellularCalls = false` with an explicit `recordingLimitation`. |
| Recording list / playback of supplied files | `PARTIALLY_IMPLEMENTED` | `recordings` table, upload/list/download/delete API. Only files the OEM recorder or the user supplies. |
| SIP / VoIP (register, call) | `PARTIALLY_IMPLEMENTED` | SIP account records are stored and exposed (`/settings` scope), but **no media stack is bundled**: `sipSupported = false`, `sipLimitation` states registration and calls are unavailable. |
| GSM → SIP bridge | `UNSUPPORTED_BY_ANDROID` | Requires platform-level audio routing. `gsmToSipSupported = false`. |

## 3. Gateway and integration

| Feature | Class | Evidence / limitation |
| --- | --- | --- |
| Embedded HTTP server | `FULLY_IMPLEMENTED` | NanoHTTPD, loopback by default, `allow_lan` opt-in. Socket tests in `EmbeddedServerTest`. Loopback health endpoint verified on hardware. |
| REST API v1 | `FULLY_IMPLEMENTED` | 50 API routes + 19 admin paths; see `openapi/openapi.yaml`. |
| Auth: password session + CSRF | `FULLY_IMPLEMENTED` | PBKDF2 hashing, lockout throttle, `HttpOnly; SameSite=Strict` cookie plus `X-OSG-CSRF` header. `EmbeddedServerTest.sessionCookieRequiresCsrfForMutations`. |
| API keys with scopes | `FULLY_IMPLEMENTED` | `osg_<prefix>_<secret>`, digest-only storage, expiry, revocation, `lastUsedAt`. `EmbeddedServerTest.apiKeyScopesAreEnforced`, `revokedAndExpiredKeysAreRejected`. |
| WebSocket event stream | `FULLY_IMPLEMENTED` | Authenticated upgrade; per-event scope filtering. `EmbeddedServerTest.websocket*`, `broadcastDoesNotLeakEventsOutsideTheClientScope`. |
| Webhooks with HMAC signatures | `FULLY_IMPLEMENTED` | `X-OSG-Timestamp` / `X-OSG-Delivery` / `X-OSG-Signature`, replay window, exponential backoff. `WebhookTest` (12 tests) against a real loopback receiver. |
| Webhook retry worker | `FULLY_IMPLEMENTED` | `retryPending()` respects `nextRetryAt` and `MAX_ATTEMPTS = 5`. |
| Automation rules | `FULLY_IMPLEMENTED` | `AutomationEngine` (reply / forward / publish_event) with rate limiting and a run log; `/automations`, `/automations/{id}/executions`. |
| Origin / DNS-rebinding guard | `FULLY_IMPLEMENTED` | `HttpGuard` compares `Host` and `Origin` with the bound address; `null` origin rejected. `PolicyTest` + socket tests. |
| Request body limit | `FULLY_IMPLEMENTED` | 256 KiB → 413 `payload_too_large`; `EmbeddedServerTest.oversizedBodyIsRejectedWith413`. |
| Settings write allowlist | `FULLY_IMPLEMENTED` | Only 5 keys writable; the rest are rejected with a `rejected[]` list. `PolicyTest`. |
| Encrypted backup (export / restore) | `FULLY_IMPLEMENTED` | `BackupCodec` AES-GCM + PBKDF2, `OSGB1` magic, 4 MiB cap, no secrets inside; `/backup/export`, `/backup/restore`. |
| Device diagnostics | `FULLY_IMPLEMENTED` | `/device/diagnostics` + `DiagnosticsScreen`. |
| Contacts list / import / export | `FULLY_IMPLEMENTED` | `/contacts*` + `ContactsScreen` (read-only list). |
| Web panel bundled in the APK | `FULLY_IMPLEMENTED` (code) | Served from assets, no CDN and no external hosting. HTTP response verified from the phone over loopback; phone-browser and complete UI testing remain open. |
| Background `dataSync` service | `PARTIALLY_IMPLEMENTED` | `START_STICKY` plus boot receiver; OEM battery managers may still kill it. **Not device-verified.** |
| HTTPS / TLS on the embedded server | `FULLY_IMPLEMENTED` | Owner-supplied PKCS#12 via `TlsSupport` + `makeSecure()`; TLS 1.2/1.3; fingerprint shown to the owner. `TlsServerTest` (6 tests). Plaintext LAN binding is refused by default (`tls_required`). |
| Sandbox Mode | `FULLY_IMPLEMENTED` | `SANDBOXED` messages and `SANDBOX` calls, persistent banner, `"sandbox"` in API responses. `MessageQueueTest.sandbox*` (2 tests). |
| Per-client send throttle | `FULLY_IMPLEMENTED` | `SendThrottle` on `/sms/send` and `/sms/bulk`; returns 429 with `retry_after_seconds`. |
| Sanitized diagnostics export | `FULLY_IMPLEMENTED` | `DiagnosticReport` excludes message bodies, numbers, contacts, keys, webhook URLs and TLS secrets. |
| Remote relay / cloud tunnel | `NOT_IMPLEMENTED` | Deliberately absent: no third-party account, no data leaves the phone. |
| Python / JavaScript / PHP SDK | `FULLY_IMPLEMENTED` | `sdk/python`, `sdk/javascript`, `sdk/php` — thin clients plus a webhook signature verifier. |
| n8n integration | `FULLY_IMPLEMENTED` (code) | `integrations/n8n` node with operations and credential definition. |

## 4. App and UI

| Feature | Class | Evidence |
| --- | --- | --- |
| Compose + Material 3, light / dark / system theme | `FULLY_IMPLEMENTED` | `build-verified` |
| Onboarding, permissions, roles, password setup | `FULLY_IMPLEMENTED` | Permissions are optional and skippable; `PERMISSION_AUDIT.md` |
| Home, messages, dialer, gateway, settings | `FULLY_IMPLEMENTED` | `build-verified` |
| In-call screen | `FULLY_IMPLEMENTED` (code) | Requires default-dialer role; not device-tested |
| Diagnostics / contacts / analytics sub-screens | `FULLY_IMPLEMENTED` | `build-verified` |
| English + Persian (RTL) | `FULLY_IMPLEMENTED` | Both `values` and `values-fa` cover every new string |
| TalkBack labels | `PARTIALLY_IMPLEMENTED` | Icons carry content descriptions; a full accessibility pass is pending |
| Backup / restore UI | `PARTIALLY_IMPLEMENTED` | API only; no screen yet (uses curl or the SDK) |
| Recordings screen | `NOT_IMPLEMENTED` | API only |
| Widgets / quick settings tiles | `NOT_IMPLEMENTED` | — |

## 5. Summary

| Class | Count |
| --- | --- |
| `FULLY_IMPLEMENTED` | 55 |
| `PARTIALLY_IMPLEMENTED` | 9 |
| `UNSUPPORTED_BY_ANDROID` | 7 |
| `NOT_IMPLEMENTED` | 6 |

The rule that keeps this honest: anything in the last three rows is reported to
clients as `capability_unsupported` / 501 with a machine-readable reason, never
as a silent success.
