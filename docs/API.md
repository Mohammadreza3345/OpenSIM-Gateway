# API reference — OpenSIM Gateway v1

Base URL: `http://127.0.0.1:8443/api/v1` (or the LAN address if the owner enabled
local-network access).

Machine-readable spec: [`openapi/openapi.yaml`](../openapi/openapi.yaml).

---

## Authentication

Two credential types are accepted. Every protected route checks a scope.

### API keys

```
Authorization: Bearer osg_<prefix>_<secret>
```

- The plaintext key is returned exactly once, when it is created.
- Only a SHA-256 digest is stored.
- Each key has explicit scopes, an optional expiry and can be revoked.
- Keys are rate limited (token bucket, per key).

### Web panel session

`POST /auth/login` sets `osg_session` as an `HttpOnly`, `SameSite=Strict`
cookie. Any state-changing request made with a session cookie must also send:

```
X-OSG-CSRF: <csrf_token>
```

The CSRF token is in the login response and in `GET /auth/session`.

Routes marked **session only** reject API keys entirely.

## Envelope

Success:

```json
{ "success": true, "data": { }, "meta": { } }
```

Failure:

```json
{ "success": false, "error": { "code": "validation_error", "message": "to is required." } }
```

List endpoints add `meta.limit`, `meta.offset`, `meta.has_more` and, when known,
`meta.total`.

## Status codes

| Code | Meaning |
| --- | --- |
| 200 | OK |
| 201 | Created |
| 202 | Accepted — queued, not sent |
| 400 | Validation error |
| 401 | Missing or invalid credentials |
| 403 | Authenticated but missing scope / permission |
| 404 | Not found |
| 405 | Wrong method for a known path |
| 409 | Conflict (no admin yet, SIM unavailable, duplicate state) |
| 429 | Rate limited — see `Retry-After` |
| 500 | Internal error (message is always generic) |
| 501 | Capability not implemented on this build |
| 503 | Capability unavailable (permission or platform missing) |

## Scopes

`device:read`, `sms:read`, `sms:send`, `sms:manage`, `calls:read`,
`calls:control`, `contacts:read`, `contacts:write`, `recordings:read`,
`recordings:manage`, `automations:manage`, `webhooks:manage`,
`settings:manage`, `admin`.

---

## Health

| Method | Path | Auth |
| --- | --- | --- |
| GET | `/health` | none |

```json
{ "success": true, "data": { "status": "ok", "uptime_seconds": 42, "version": "1.0.0" } }
```

## Device

| Method | Path | Scope |
| --- | --- | --- |
| GET | `/device/status` | `device:read` |
| GET | `/device/capabilities` | `device:read` |
| GET | `/device/sims` | `device:read` |
| GET | `/device/network` | `device:read` |
| GET | `/device/storage` | `device:read` |
| GET | `/device/version` | none |

`GET /device/capabilities` returns, for each capability, one of `supported`,
`permission_required`, `role_required`, `not_implemented` or
`capability_unsupported`, plus a human-readable note. This is the endpoint to
trust when a feature appears to be missing.

`GET /device/version` (no auth, by design):

```json
{ "success": true, "data": { "app_version": "1.0.0", "android_version": "14", "model": "Pixel 6", "api": "v1" } }
```

## Auth

| Method | Path | Auth |
| --- | --- | --- |
| POST | `/auth/login` | none (throttled) |
| POST | `/auth/logout` | session only |
| GET | `/auth/session` | session only |

`POST /auth/login`

```json
{ "password": "your-password" }
```

→ `200` with `data.expires_at`, `data.csrf_token` and a `Set-Cookie` header.
After 5 failed attempts the account locks for an increasing period (429).

## SMS

### Sending

| Method | Path | Scope |
| --- | --- | --- |
| POST | `/sms/send` | `sms:send` |
| POST | `/sms/bulk` | `sms:send` |
| POST | `/sms/schedule` | `sms:send` |
| POST | `/sms/messages/{id}/retry` | `sms:send` |
| POST | `/sms/messages/{id}/cancel` | `sms:send` |

`POST /sms/send`

```json
{
  "to": "+15551234567",
  "message": "Hello",
  "sim": { "slot": 0 },
  "reference": "crm-ticket-42"
}
```

- `sim` may be `{ "slot": 0 }` or `{ "subscription_id": 2 }`; omit it to let the
  device choose.
- `Idempotency-Key: <string>` header: replaying the same key returns the original
  job instead of sending twice.
- `reference` is an opaque string echoed back in events and webhooks.

→ `202`:

```json
{ "success": true, "data": { "id": "sms_...", "status": "QUEUED", "segments": 1 } }
```

`202` means **accepted by the gateway**, nothing more. `SENT` means the platform
accepted the SMS. `DELIVERED` means a delivery report arrived.
`SEND_OUTCOME_UNKNOWN` means the radio may or may not have transmitted: **that
state is never retried automatically**, because a retry can duplicate a message.

`POST /sms/bulk` takes `{ "messages": [ ... ] }`, at most 100 items, and returns
`{ "accepted": [...], "rejected": [...] }` with per-index results.

`POST /sms/schedule` adds `"scheduled_at": <epoch millis>`, which must be in the
future.

### Reading

| Method | Path | Scope |
| --- | --- | --- |
| GET | `/sms/inbox` | `sms:read` |
| GET | `/sms/sent` | `sms:read` |
| GET | `/sms/failed` | `sms:read` |
| GET | `/sms/scheduled` | `sms:read` |
| GET | `/sms/conversations` | `sms:read` |
| GET | `/sms/messages/{id}` | `sms:read` |
| DELETE | `/sms/messages/{id}` | `sms:manage` |
| GET | `/sms/queue` | `sms:read` |
| POST | `/sms/queue/pause` | `sms:manage` |
| POST | `/sms/queue/resume` | `sms:manage` |

List endpoints accept `?limit=1..200` (default 50) and `?offset=` (default 0).
`GET /sms/inbox` returns `403 permission_denied` when `READ_SMS` is not granted —
it does not return an empty list pretending there are no messages.

## Calls

| Method | Path | Scope |
| --- | --- | --- |
| POST | `/calls/dial` | `calls:control` |
| GET | `/calls/active` | `calls:read` |
| GET | `/calls/history` | `calls:read` |
| GET | `/calls/missed` | `calls:read` |
| GET | `/calls/{id}` | `calls:read` |
| POST | `/calls/{id}/answer` | `calls:control` |
| POST | `/calls/{id}/reject` | `calls:control` |
| POST | `/calls/{id}/hangup` | `calls:control` |
| POST | `/calls/{id}/hold` | `calls:control` |
| POST | `/calls/{id}/resume` | `calls:control` |
| POST | `/calls/{id}/dtmf` | `calls:control` |
| POST | `/calls/{id}/notes` | `calls:control` |

`POST /calls/dial` uses `ACTION_CALL`; the call itself is placed by the
platform dialer. Emergency numbers are rejected: a remote client can never dial
them.

In-call controls answer/reject/hangup/hold/resume/DTMF require a registered
`InCallService` (default dialer role). This build has none, so those routes
return `501 not_implemented` with an explanation. They are not silently ignored
and never report success.

## Recordings

| Method | Path | Scope |
| --- | --- | --- |
| GET | `/recordings` | `recordings:read` |
| GET | `/recordings/{id}` | `recordings:read` |
| GET | `/recordings/{id}/download` | `recordings:manage` |
| DELETE | `/recordings/{id}` | `recordings:manage` |

The route group exists for stored files. Two-sided cellular call recording is not
possible through public Android APIs, so this build produces none; the capability
is reported as `capability_unsupported`.

## Events

| Method | Path | Scope |
| --- | --- | --- |
| GET | `/events` | `device:read` (WebSocket upgrade) |

`ws://127.0.0.1:8443/api/v1/events` with the same `Authorization` header (or the
session cookie) authenticates the socket. The server emits JSON frames:
`message.queued`, `message.sent`, `message.delivered`, `message.failed`,
`message.received`, `call.ringing`, `call.ended`, `gateway.started`,
`gateway.stopped`. Clients may only subscribe; the socket accepts no commands
other than a `ping` keepalive.

## Settings

| Method | Path | Scope |
| --- | --- | --- |
| GET | `/settings` | `settings:manage` |
| PATCH | `/settings` | `settings:manage` |

Includes server bind mode, port, queue limits, hourly/daily send caps, webhook
retry policy and the opt-out list.

## Administration

| Method | Path | Scope |
| --- | --- | --- |
| GET | `/audit` | `admin` |
| GET | `/api-keys` | `admin` |
| POST | `/api-keys` | `admin` |
| DELETE | `/api-keys/{id}` | `admin` |
| POST | `/admin/password` | session only |

`POST /api-keys`

```json
{ "name": "CI deploy", "scopes": ["sms:read", "sms:send"], "expires_at": 1767225600000 }
```

→ `201` with `data.api_key` — the only time the plaintext key is ever returned.

`POST /admin/password` takes `{ "current_password", "new_password" }`, requires a
web session, and invalidates all existing sessions.

## Webhooks

Webhooks are configured through settings and delivered with:

```
X-OSG-Signature: t=<unix-seconds>,v1=<hex hmac-sha256>
```

The signed payload is `"<t>." + rawBody`. Verify it with the shared secret before
trusting anything in the body. URLs must be `https` (http is only allowed for
loopback in development) and are rejected when they resolve to loopback, private
or link-local addresses.

Retries use exponential backoff and stop after the configured attempt count; the
attempt log is visible in the panel. Delivery never blocks the SMS pipeline.
