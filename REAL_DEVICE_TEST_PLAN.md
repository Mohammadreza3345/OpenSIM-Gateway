# Real-device test plan

The first run of this plan happened on **2026-12-09** on a Samsung SM-A528B
(Android 14, two SIMs). It covered steps 1, 2, 4, 6–7, 9, 11, 12, 16, 20, 22
and 23. Everything else is still open; the sign-off table at the end says which
area each remaining step belongs to. A step is never marked passed until it was
actually executed on a phone.

## 0. Prerequisites

| Item | Why |
| --- | --- |
| A phone on **Android 10 (API 29) or newer**, with a SIM that can send SMS | minSdk is 29 |
| A second phone (or a friend) that can send you an SMS and call you | receive tests |
| USB debugging + `adb` | `adb install`, `adb logcat`, `adb forward` |
| `adb install -r app/build/outputs/apk/debug/app-debug.apk` | use the **debug** APK for the first pass; the release APK is unsigned |
| A desktop browser on the same machine (for `adb forward`) | web panel and API tests |
| The SDK or `curl` | `sdk/python`, `sdk/javascript`, `sdk/php` |

Record for every step: pass/fail, the `adb logcat` line if it failed, and the
phone model + Android build. A step that cannot be run (no second SIM, no
second phone) is recorded as **blocked**, never as passed.

---

## 1. Install and first run

1. `adb install -r app/build/outputs/apk/debug/app-debug.apk` → installs without `INSTALL_FAILED_*`.
2. Launch the app. Onboarding appears, no crash.
3. Grant the SMS role (`ROLE_SMS`) and the dialer role (`ROLE_DIALER`) when asked.
   - **Expect** the system role dialogs. Deny once, re-enter onboarding, grant on
     the second attempt: the app must explain, not crash.
4. Set an admin password ≥ 12 characters. Kill and relaunch: the login screen
   shows, the password works, a wrong password is refused.
5. `adb shell dumpsys package com.opensim.gateway | grep -i role` → the roles are held.

**Failure signatures**: crash on launch, onboarding loop, password accepted then
rejected after restart (keystore/DB mismatch).

## 2. Gateway over loopback

6. Start the gateway from the UI (default port 8443).
7. `adb forward tcp:8443 tcp:8443`, then on the desktop:
   - `curl -s http://127.0.0.1:8443/api/v1/health` → `{"status":"ok"}`
   - `curl -s -i http://127.0.0.1:8443/api/v1/device/status` → **401**
8. Log in with the password (`POST /api/v1/auth/login`), keep the cookie, retry
   the same request → 200. Then repeat the mutation **without** `X-OSG-CSRF` →
   **403 `csrf_failed`**.
9. Load the web panel at `http://127.0.0.1:8443/` in the desktop browser: it
   renders, styles load from the APK (no network calls to a CDN — check the
   Network tab), and log-in works.
10. Create an API key with `device:read` only. Use it on `POST /sms/send` → **403
    `insufficient_scope`**. Create one with `sms:send` → 202.

**Failure signatures**: 403 on `/health` (the origin guard is too strict for the
browser), 500 on the panel, a CDN request in the Network tab.

## 3. Send SMS

11. `POST /api/v1/sms/send` with `{"to":"<a number you own>","message":"osg test 1"}`
    → 202 `QUEUED`, then poll `GET /api/v1/sms/messages/{id}` until `SENT`.
12. The SMS arrives on the other phone, from the expected SIM.
13. Airplane mode on, send again → the message stays `QUEUED`; turn airplane mode
    off → it sends within one queue tick and is **not duplicated**.
14. Send a 400-character message: it arrives as multipart, and the status shows
    the right segment count.
15. Send to a number on the opt-out list → refused, no SMS is sent.
16. `POST /api/v1/sms/messages/{id}/cancel` on a queued message → `CANCELLED`,
    and it never arrives. (This path was broken before this round; it is the
    single most important regression to confirm on hardware.)

## 4. Receive SMS

17. From the other phone, send an SMS to the phone. It appears in the app and in
    `GET /api/v1/sms/inbox`, with the correct timestamp and SIM.
18. Configure a webhook to a receiver you control (`https://` only). Send an SMS:
    the delivery arrives with `X-OSG-Signature`; `WebhookDispatcher.verify`
    (or the SDK helper) accepts it. Replay the same request an hour later → your
    receiver must reject it on the timestamp.
19. Enable a template + automation rule that replies to a keyword; send that
    keyword → exactly one automated reply, and `/automations/{id}/executions`
    shows the run.

## 5. Calls

20. `POST /api/v1/calls/dial` with your own second number → the phone places the
    call, `GET /api/v1/calls/active` lists it, and `POST /calls/{id}/hangup`
    ends it.
21. Call the phone from the other number → the incoming-call notification
    appears **even when the screen is locked** (full-screen intent), answer from
    the app, then hang up from the other side. `/calls/history` shows the call
    with a duration.
22. Try to dial `112` / `911` through the API → refused with a clear error and
    **no call is placed**. This is the one test to run before anything else in a
    real deployment.
23. Hold / resume / DTMF on a live call → the state in `/calls/active` follows.

**Failure signatures**: `capability_unsupported` 501 on every in-call command
means the `InCallService` is not bound (dialer role lost after a reboot), not
that the API is broken.

## 6. Background survival

24. Start the gateway, lock the screen, wait 15 minutes, then `curl /health` via
    `adb forward` → still 200.
25. Reboot the phone. Without opening the app, wait for the boot receiver, then
    `curl /health` → 200.
26. On an aggressive OEM (Xiaomi, Huawei, Samsung), repeat 24. If it fails,
    record the OEM and check the battery-optimisation setting; this is expected
    on some vendors and is why `BUILD_STATUS.md` calls it "best effort".

## 7. Data safety

27. Export a backup with a passphrase, delete a conversation, restore → the
    conversation is back and nothing is duplicated.
28. Restore with the wrong passphrase → refused, existing data untouched.
29. Kill the app during a send. On restart, no message is silently resent; a
    message whose outcome is unknown is reported as `SEND_OUTCOME_UNKNOWN` and
    the API refuses to retry it.

## 8. Upgrade

30. Install the **previous** build over a database with messages, then install
    this build. The app opens, messages are still there, and templates work
    (this exercises `MIGRATION_1_2` on a real v1 database — the automated tests
    do not).

## Sign-off

| Area | Steps | Result | Device / Android | Notes |
| --- | --- | --- | --- | --- |
| Install & roles | 1–5 | **partial** | SM-A528B / 14 | install, launch and both roles checked with `adb`; the role dialogs and password flow were not walked through by hand |
| Gateway & auth | 6–10 | **partial** | SM-A528B / 14 | health 200, anonymous status 401, panel rendered, scope refusal 403; login + CSRF + full key matrix not run |
| Send SMS | 11–16 | **partial pass** | SM-A528B / 14 | three real messages `QUEUED → SENT → DELIVERED`, cancel worked; airplane mode, multipart and opt-out not run |
| Receive SMS & webhooks | 17–19 | **blocked** | — | the app does not hold the SMS role |
| Calls | 20–23 | **pass (except 21)** | SM-A528B / 14 | dial, `/calls/active`, hold, resume, DTMF, hangup and emergency refusal observed; incoming call not run |
| Background | 24–26 | **not run** | — | |
| Data safety | 27–29 | **not run** | — | |
| Migration | 30 | **not run** | — | |

A build may be called **device-tested** only when every row is `pass`, or a
failure is understood and documented in `DEVICE_COMPATIBILITY.md`.
