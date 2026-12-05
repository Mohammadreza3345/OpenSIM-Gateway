# Roadmap

Ordered by what unblocks real use, not by what is fun to build. Anything that
cannot be done with public Android APIs is listed last, as explicitly out of
scope.

## 0.1 — Prove it on hardware (next)

The build compiles and its logic is unit-tested, but it has never run on a phone.

- [ ] Install on a physical device and complete onboarding end to end.
- [ ] Send a real SMS and observe `QUEUED → SENDING → SENT → DELIVERED`.
- [ ] Receive an SMS as the default SMS app, including a multipart message.
- [ ] Verify the foreground service survives screen-off for an hour on MIUI,
      One UI and stock Android; document what each requires.
- [ ] Load the web panel from another device in LAN mode.
- [ ] Record results in `DEVICE_COMPATIBILITY.md`.

## 0.2 — Reliability

- [x] Integration test for the embedded server against a real socket: routing,
      auth, scope rejection, 405 and 404, body size limit (`EmbeddedServerTest`).
- [x] Integration test for the WebSocket handshake and event fan-out.
- [x] Webhook delivery test against a local receiver, including signature
      verification and backoff (`WebhookTest`).
- [ ] Crash-recovery test on a device: kill the process mid-send and confirm the
      message lands in `SEND_OUTCOME_UNKNOWN`, not `QUEUED`.
- [x] Room migration scaffolding: schema v2 exported, `MIGRATION_1_2` written.
- [ ] Execute `MIGRATION_1_2` against a real v1 database (instrumented test).

## 0.3 — Default dialer (optional, heavy)

Only if it can be done honestly:

- [x] Register an `InCallService` behind the default-dialer role.
- [x] Implement answer / reject / hangup / hold / resume / DTMF; the endpoints
      become real when the role is held.
- [x] Keep the endpoints returning `501 capability_unsupported` when the role is
      not held.
- [ ] Verify the whole flow on a physical phone (`REAL_DEVICE_TEST_PLAN.md`).
- [ ] Populate call history from `CallLog` where permission is granted.

Code-complete, hardware-unproven.

## 0.4 — Usability

- [x] Contacts screen backed by `ContactsContract` with the existing
      `contacts:read` / `contacts:write` scopes.
- [x] Backup and restore of settings and the queue (encrypted, secrets excluded;
      API only).
- [ ] Automation rules UI over the existing rule table (keyword → forward,
      auto-reply, webhook).
- [ ] Backup/restore and recordings screens.
- [ ] Accessibility pass: TalkBack labels on every control, contrast audit.

## 0.5 — Transport security

- [ ] Optional TLS on the embedded server with a user-supplied certificate, or
      an explicit, visible warning that LAN mode is cleartext
      (`SECURITY_AUDIT.md` S-1).

## 1.0 — Stability promise

- [ ] A device matrix with at least three OEMs tested.
- [ ] Signed release builds published as GitHub Releases.
- [ ] Documented, tested upgrade path for every schema version.

## Out of scope — permanently

These are not "later"; they are not possible or not appropriate:

- Two-sided cellular call recording via public APIs. It cannot be done.
- MMS send/receive without carrier-side cooperation.
- RCS.
- Hidden APIs, root-only features, or anything that requires bypassing a platform
  permission.
- A hosted relay service operated by this project.
- Faking any capability. If a future Android version removes an API, the feature
  becomes `capability_unsupported` and says so.

## How to influence this list

Open an issue describing the real workflow you are trying to support. Concrete
use cases move items up; "add everything" does not.
