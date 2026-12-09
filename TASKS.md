# TASKS.md

Tracks the implementation state. Update it with every milestone. `[x]` means the
code exists **and** was compiled; device verification is tracked separately in
`BUILD_STATUS.md`.

## Milestone 1 — Foundation

- [x] Gradle multi-module project (app, core:*, telephony, gateway)
- [x] Version catalog with pinned dependencies
- [x] Material 3 theme (teal/blue), light/dark/system
- [x] English + Persian strings (RTL safe)
- [x] Onboarding: welcome, modes, permissions, roles, administrator password
- [x] Room database with entities, DAOs, exported schema, migration hook
- [x] Security foundation: Keystore secrets, PBKDF2, API key digests, scopes
- [x] Repository documentation (README en/fa, AGENTS, SPEC, ARCHITECTURE)

## Milestone 2 — Messaging

- [x] SmsManager dispatch with per-SIM subscription
- [x] Sent/delivered callback receivers wired to the state machine
- [x] Default-SMS-app delivery receiver with multipart assembly
- [x] Conversation list, conversation detail, composer, de-duplicated store
- [x] Queue with retries, backoff, idempotency, limits, opt-out
- [x] Scheduled messages
- [x] Read inbox/sent/failed from the platform provider
- [ ] MMS send/receive pipeline
- [ ] Quick reply notifications
- [x] Message templates (store, `{{placeholders}}`, `/sms/templates`, `template_id` on send)
- [ ] Message templates UI
- [x] Encrypted backup/restore of gateway metadata (API; no screen yet)

## Milestone 3 — Embedded gateway

- [x] NanoHTTPD server with loopback default and LAN opt-in
- [x] Router with method/path matching and 404/405 semantics
- [x] API auth (Bearer keys, sessions, CSRF, scopes)
- [x] Device, SMS, calls, recordings, contacts, automations, webhooks, statistics APIs
- [x] WebSocket event stream
- [x] Webhook dispatcher with HMAC, retries, attempt log
- [x] Web panel packaged in the APK
- [x] OpenAPI document (65 paths)
- [x] API request tests against the real server (`EmbeddedServerTest`, real sockets on the JVM)

## Milestone 4 — Phone

- [x] Dialer screen (place cellular call)
- [x] Default dialer role qualification (device verified 2026-12-09, SM-A528B)
- [x] `InCallService` implementation (device verified: binds while the role is held)
- [x] Answer/reject/hold/resume/DTMF (device verified for hold/resume/DTMF/hangup on outgoing calls; answer/reject of an incoming call still untested)
- [x] Incoming call UI (full-screen intent; device-unverified)
- [ ] Call log import from the provider

## Milestone 5 — Administration

- [x] API key management
- [x] Contacts read/create/delete through the provider
- [x] Automation rule storage + execution log model
- [x] Automation engine execution (reply / forward / publish_event, rate limited)
- [ ] Backup and restore UI (API exists)
- [x] Contacts screen, analytics screen
- [ ] Recordings screen
- [ ] CSV contact import (returns `501` by design: partial address-book writes cannot be rolled back)

## Milestone 6 — Reliability

- [x] Foreground service with persistent notification
- [x] Queue sweep + webhook retry workers
- [x] Boot recovery attempt
- [x] Diagnostics screen (service, queue, storage, permissions)
- [ ] 24h / 72h reliability procedure executed on a device

## Milestone 7 — Remote access

- [ ] Optional relay component
- [ ] `RemoteDeviceEntity`/`CommandEntity` DAOs and pairing flow
- [x] Python / JavaScript / PHP SDKs (`sdk/`)
- [x] n8n integration (`integrations/n8n`)
- [ ] Home Assistant / Asterisk examples

## Milestone 8 — Advanced communications

- [ ] SIP account management UI and stack integration
- [ ] Recording provider interface with an OEM implementation
- [ ] GSM→SIP research notes and compatibility matrix

## Milestone 9 — Release

- [x] GPL-3.0 license, notices, contributing, security, privacy docs
- [x] GitHub Actions workflow (build, unit tests, lint, debug APK)
- [x] Issue and PR templates
- [ ] Signed release build instructions validated end to end
- [ ] Accessibility review
