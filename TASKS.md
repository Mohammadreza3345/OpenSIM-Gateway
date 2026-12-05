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
- [ ] Message templates UI
- [ ] Backup/restore of gateway metadata

## Milestone 3 — Embedded gateway

- [x] NanoHTTPD server with loopback default and LAN opt-in
- [x] Router with method/path matching and 404/405 semantics
- [x] API auth (Bearer keys, sessions, CSRF, scopes)
- [x] Device, SMS, calls, recordings, contacts, automations, webhooks, statistics APIs
- [x] WebSocket event stream
- [x] Webhook dispatcher with HMAC, retries, attempt log
- [x] Web panel packaged in the APK
- [x] OpenAPI document
- [ ] API request tests against the real server (needs instrumentation runner)

## Milestone 4 — Phone

- [x] Dialer screen (place cellular call)
- [ ] Default dialer role qualification
- [ ] `InCallService` implementation
- [ ] Answer/reject/hold/resume/DTMF
- [ ] Incoming call UI
- [ ] Call log import from the provider

## Milestone 5 — Administration

- [x] API key management
- [x] Contacts read/create/delete through the provider
- [x] Automation rule storage + execution log model
- [ ] Automation engine execution (triggers/conditions/actions)
- [ ] Backup and restore UI
- [ ] Contacts screen, analytics screen, recordings screen
- [ ] CSV contact import

## Milestone 6 — Reliability

- [x] Foreground service with persistent notification
- [x] Queue sweep + webhook retry workers
- [x] Boot recovery attempt
- [ ] Diagnostics screen with service state timeline
- [ ] 24h / 72h reliability procedure executed on a device

## Milestone 7 — Remote access

- [ ] Optional relay component
- [ ] `RemoteDeviceEntity`/`CommandEntity` DAOs and pairing flow
- [ ] Python / JavaScript / PHP SDKs
- [ ] n8n / Home Assistant / Asterisk examples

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
