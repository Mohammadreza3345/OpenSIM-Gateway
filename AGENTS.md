# AGENTS.md — working rules for this repository

This file is the contract for any agent or human contributor making changes here.

## Non-negotiables

1. **Never fabricate capability.** If Android does not allow something (two-sided
   cellular call recording, RCS, MMS without carrier support, cellular audio
   injection), the code must return an explicit unsupported error
   (`capability_unsupported`, HTTP 501) and the UI must say so.
2. **Never fabricate verification.** `BUILD_STATUS.md` may only claim a command
   was run when it really was. Do not write "tests pass" without the output.
3. **Never report delivery you did not observe.** `SENT` and `DELIVERED` are set
   only from platform callbacks. `SEND_OUTCOME_UNKNOWN` must never be retried
   automatically — resending can duplicate a real SMS.
4. **No hidden recording, no Accessibility abuse, no hidden-API reflection, no
   root escalation.** These are project-ending problems, not shortcuts.
5. **Local-first.** The server binds to loopback unless the owner opts into LAN
   access. No telemetry, no third-party analytics, no CDN assets.
6. **Secrets never enter the repository.** API keys, signing material, session
   tokens, recordings and message bodies stay out of git and logs.

## Where things live

| Concern | Location |
| --- | --- |
| Message lifecycle / queue | `gateway/.../MessageQueueService.kt` |
| REST routes | `gateway/.../ApiRoutes.kt`, `AdminRoutes.kt` |
| Auth, keys, sessions | `gateway/.../AuthService.kt`, `core/security` |
| Embedded server + WebSocket | `gateway/.../EmbeddedGatewayServer.kt` |
| Webhooks | `gateway/.../WebhookDispatcher.kt` |
| Android adapters (ports) | `app/.../AndroidPorts.kt` |
| Wiring / lifecycle | `app/.../AppContainer.kt` |
| UI | `app/.../ui/` |
| Web panel | `app/src/main/assets/web/` |

## Change checklist

- [ ] `./gradlew :app:assembleDebug` succeeds.
- [ ] `./gradlew testDebugUnitTest` succeeds (or failures are reported honestly).
- [ ] New user-visible text is in `strings.xml` (English) and `values-fa`.
- [ ] New endpoints declare a scope and are documented in `openapi/openapi.yaml`.
- [ ] New state transitions are covered by a unit test in `gateway/src/test`.
- [ ] `BUILD_STATUS.md`, `TASKS.md` and `CAPABILITIES.md` updated if behaviour changed.
- [ ] No secrets, no real phone numbers, no personal data in fixtures.

## Style

- Kotlin official style, 4-space indent, no wildcard imports.
- Prefer explicit data flow over reflection and over annotation magic.
- Every public gateway function documents the failure it can return.
- Suspend functions for anything that touches storage or the network.

## Do not

- Do not add Firebase, Google Play Services or any proprietary SDK.
- Do not add a cloud dependency that is required for local operation.
- Do not add a second HTTP framework; the embedded server is NanoHTTPD by design
  (verified Android compatible). If it must change, prove the replacement works
  on Android first.
- Do not reformat files you did not otherwise touch.
