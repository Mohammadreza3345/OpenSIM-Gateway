# Architecture

## Module graph

```
        :app
   ┌──────┼───────────┬────────────┐
 :gateway  :telephony  :core:security
   │            │            │
   ├── :core:database ───────┤
   ├── :core:models ─────────┤
   └── :core:common ─────────┘
```

`:gateway` never imports `android.*`. It talks to the device through ports, which
` :app` implements. `:telephony` wraps the platform SMS/SIM/role APIs and is the
only module that touches `SmsManager` and `SubscriptionManager`.

## Runtime composition

```
MainActivity ──► AppContainer (single process-wide container)
                    ├── OpenSimDatabase (Room)
                    ├── AuthService        (keys, sessions, audit)
                    ├── MessageQueueService(state machine, limits, idempotency)
                    ├── EventHub           (persist + fan-out)
                    ├── WebhookDispatcher  (HMAC, retries)
                    ├── Router             (REST + scope enforcement)
                    └── EmbeddedGatewayServer (NanoHTTPD/NanoWSD)
GatewayForegroundService ──► owns the server and the queue tick loop
```

The container is created in `Application.onCreate`, so broadcast receivers,
the service and the UI share exactly one database and one state machine.

## Request path

```
HTTP request
  → EmbeddedGatewayServer.serveHttp   (size limit, method mapping)
  → Router.dispatch                   (path match, 404/405)
  → authenticator                     (Bearer key or session cookie + CSRF)
  → scope check                       (403 with the missing scope named)
  → route handler                     (validation, persistence, ApiError)
  → JSON envelope                     ({success,data,meta} | {success:false,error})
```

Handlers are suspend functions, so they may use Room and Kotlin coroutines
without blocking the HTTP thread pool.

## Message queue

`enqueue` validates the recipient, body length, permission, opt-out list, hourly
and daily caps and the idempotency key, then writes a `messages` row and an
`outgoing_jobs` row in one logical step. `processDue` transitions the job to
`SENDING`, dispatches through `SmsTransport`, and reacts to the result:

- accepted → wait for the platform callback (`SENT`/`DELIVERED`);
- definite failure → bounded exponential backoff, then `FAILED`;
- ambiguous dispatch → `SEND_OUTCOME_UNKNOWN`, no automatic retry.

`sweepStaleSending` converts sends that never produced a callback into
`DELIVERY_UNKNOWN` after fifteen minutes.

## Persistence

Room, schema exported to `core/database/schemas`. No destructive fallback is
enabled: migrations are explicit (`OpenSimDatabase.MIGRATIONS`). Platform
providers stay the source of truth for SMS, contacts and call log; the gateway
store holds queue state, gateway metadata, keys, webhooks, events, audit records
and automation rules.

## Events

`EventHub.publish` fans out to in-process listeners (WebSocket clients), to the
webhook dispatcher, and to the durable `events` table for replay. Event ids are
prefixed (`evt_…`) and every webhook delivery is recorded with its attempt number,
response code and next retry time.

## Security boundaries

| Boundary | Control |
| --- | --- |
| Inbound HTTP | API key/session auth, scope check, CSRF for mutations, size limits |
| Secrets at rest | Android Keystore AES-GCM for webhook/SIP secrets; PBKDF2 for the password |
| API keys | SHA-256 digest only, prefix + scopes + optional expiry + revocation |
| Outbound webhooks | URL validation (no loopback/private/169.254), HMAC signature, retries |
| Logs | phone numbers, tokens and bodies redacted by `Redactor` |
| Storage | app-private directory, excluded from cloud backup |

## Known limits baked into the design

- No `InCallService`: in-call control returns 501 instead of pretending.
- No MMS pipeline: the MMS receiver records the event and reports that download is
  not implemented.
- No SIP stack: the UI and API report SIP as unavailable.
- No call recording: `RecordingPort` exists so an OEM-backed provider can be
  added, but the shipped implementation reports unsupported.
