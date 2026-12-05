# OpenSIM Gateway for n8n

An n8n community node for the gateway running on your own phone: send SMS, send
bulk and scheduled SMS, read the queue, and read device state. Inbound events
(arriving SMS, calls) use the gateway's **outbound webhook** plus n8n's generic
**Webhook** node.

## Install

Custom nodes are installed into an n8n instance's `~/.n8n/custom` directory:

```bash
mkdir -p ~/.n8n/custom
cp -R integrations/n8n ~/.n8n/custom/n8n-nodes-opensim-gateway
# restart n8n
```

Then add the **OpenSIM Gateway API** credential:

| Field | Value |
| --- | --- |
| Base URL | `http://127.0.0.1:8443` (through `adb forward` or a tunnel) or `http://<phone-ip>:8443` with `server.allow_lan` on |
| API Key | an `osg_…` key created in the app |

Grant only what the workflow needs: `sms:send`, `sms:read`, `calls:control`,
`device:read`. The credential's test request calls `/device/status`.

Cleartext warning: with `allow_lan` the key travels unencrypted over the Wi-Fi.
Keep n8n on the same trusted host and forward the port, or terminate TLS in front
of the gateway (see `SECURITY_AUDIT.md` S-1).

## Operations

| Resource | Operation | Route |
| --- | --- | --- |
| SMS | Send | `POST /sms/send` (supports `idempotency_key`) |
| SMS | Send Bulk | `POST /sms/bulk` |
| SMS | Schedule | `POST /sms/schedule` |
| SMS | Get Many / Get | `GET /sms/inbox`, `GET /sms/messages/{id}` |
| SMS | Cancel / Retry | `POST /sms/messages/{id}/cancel`, `…/retry` |
| SMS | Queue Status | `GET /sms/queue` |
| Call | Dial / Active / History | `POST /calls/dial`, `GET /calls/active`, `GET /calls/history` |
| Device | Status / Capabilities / Diagnostics / SIMs | `GET /device/…` |
| Statistics | — | `GET /statistics/overview` |

### Why Retry can fail with 409

If a send's outcome is unknown (`SEND_OUTCOME_UNKNOWN`), the gateway refuses to
resend: the SMS may already have been delivered, and a duplicate is worse than a
manual check. Read `/sms/messages/{id}`, confirm with the recipient, then use
`Retry` only after the state is known. Do not wrap Retry in a loop.

## Receiving events (inbound)

1. In n8n, add a **Webhook** node, copy its production URL — it must be `https`.
2. In the app, add a webhook for `sms.received` (and/or `call.incoming`) with that
   URL. The gateway stores the signing secret; copy its value when it is shown,
   it cannot be read back.
3. In n8n, verify before trusting the payload:

```js
const crypto = require("crypto");

const secret = $env.OSG_WEBHOOK_SECRET;
const raw = $json.body ?? "";                    // the raw JSON string
const header = $json.headers["x-osg-signature"] ?? "";
const parts = Object.fromEntries(header.split(",").map((p) => p.trim().split("=")));
const timestamp = Number(parts.t);
if (!Number.isFinite(timestamp) || Math.abs(Date.now() / 1000 - timestamp) > 300) {
  throw new Error("stale webhook");               // replay window
}
const expected = crypto
  .createHmac("sha256", secret)
  .update(`${timestamp}.${raw}`)
  .digest("hex");
if (expected !== (parts.v1 ?? "").toLowerCase()) throw new Error("bad signature");
```

4. Also de-duplicate on `X-OSG-Delivery` (store it for a few minutes): the
   gateway retries failed deliveries, and a retry is a second POST.

Import `workflows/sms-to-slack.example.json` for a working starting point
(incoming SMS → filter keyword → notify).

## Behaviour that is intentional

- No SIM available → `409 sim_unavailable`. There is no silent fallback to
  another SIM, because that would send from the wrong number.
- Unsupported capability → `501 capability_unsupported` with a reason. In n8n
  this shows up as a node error, which is the correct outcome.
- Emergency numbers are refused server-side and cannot be overridden from n8n.
