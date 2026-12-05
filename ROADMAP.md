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

- [ ] Integration test for the embedded server against a real socket: routing,
      auth, scope rejection, 405 and 404, body size limit.
- [ ] Integration test for the WebSocket handshake and event fan-out.
- [ ] Webhook delivery test against a local receiver, including signature
      verification and backoff.
- [ ] Crash-recovery test: kill the process mid-send and confirm the message
      lands in `SEND_OUTCOME_UNKNOWN`, not `QUEUED`.
- [ ] Room migration test scaffolding before the first schema change.

## 0.3 — Default dialer (optional, heavy)

Only if it can be done honestly:

- [ ] Register an `InCallService` behind the default-dialer role.
- [ ] Implement answer / reject / hangup / hold / DTMF and make the `501`
      endpoints real.
- [ ] Populate call history from `CallLog` where permission is granted.
- [ ] Keep the endpoints returning `501` when the role is not held.

This is a large change and it changes the app's permission profile. It will not
be rushed.

## 0.4 — Usability

- [ ] Contacts screen backed by `ContactsContract` with the existing
      `contacts:read` / `contacts:write` scopes.
- [ ] Automation rules UI over the existing rule table (keyword → forward,
      auto-reply, webhook).
- [ ] Backup and restore of settings and the queue (no message bodies by
      default).
- [ ] Accessibility pass: TalkBack labels on every control, contrast audit.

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
