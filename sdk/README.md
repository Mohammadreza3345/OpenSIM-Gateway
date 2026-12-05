# SDKs

Thin clients for the gateway REST API, plus the webhook verification helper that
must match the server byte for byte. They use the standard library of each
language, so there is nothing to install.

| Language | File | Runtime |
| --- | --- | --- |
| Python | `python/opensim_gateway.py` | Python 3.8+, no dependencies |
| JavaScript | `javascript/opensim-gateway.mjs` | Node 18+, Bun, Deno, browsers |
| PHP | `php/OpenSimGateway.php` | PHP 7.4+, `ext-curl` |

## Connecting

The gateway listens on the phone. Reach it in one of three ways:

1. **Same Wi-Fi** — enable `server.allow_lan` in the app, then use
   `http://<phone-ip>:8443`. Traffic is **cleartext** (see `SECURITY_AUDIT.md`
   S-1); treat the network as trusted.
2. **USB, no LAN** — `adb forward tcp:8443 tcp:8443`, then `http://127.0.0.1:8443`.
   Nothing is exposed to the network; this is the recommended default.
3. **Behind your own reverse proxy** — terminate TLS there and forward to the
   phone over a tunnel.

## Authentication

Two mechanisms exist and they are not interchangeable:

- **API key** (machine-to-machine): `Authorization: Bearer osg_<prefix>_<secret>`.
  Create it in the app or via `POST /api/v1/api-keys`; it carries explicit
  scopes. Use the smallest set.
- **Session** (the web panel): `POST /api/v1/auth/login` returns an
  `HttpOnly; SameSite=Strict` cookie **and** a `csrf_token`. Every mutation needs
  that token in the `X-OSG-CSRF` header. The SDKs do this for you in `login()`.

## Python

```python
from opensim_gateway import OpenSimGateway

gw = OpenSimGateway("http://127.0.0.1:8443", api_key="osg_ab12_...")
print(gw.capabilities())                 # read this before assuming a feature
accepted = gw.send_sms("+15550001111", "build finished", idempotency_key="build-42")
gw.message(accepted["data"]["id"])       # QUEUED → SENT → DELIVERED
```

## JavaScript

```js
import { OpenSimGateway, verifyWebhook } from "./opensim-gateway.mjs";

const gw = new OpenSimGateway("http://127.0.0.1:8443", { apiKey: process.env.OSG_KEY });
await gw.sendSms("+15550001111", "hello", { idempotencyKey: "order-1001" });

// Express-style receiver
app.post("/osg", express.raw({ type: "application/json" }), async (req, res) => {
  const ok = await verifyWebhook(process.env.OSG_WEBHOOK_SECRET, req.headers, req.body.toString());
  if (!ok) return res.status(401).end();      // also de-duplicate X-OSG-Delivery
  res.status(204).end();
});
```

## PHP

```php
require __DIR__ . '/OpenSimGateway.php';

$gw = new OpenSimGateway('http://127.0.0.1:8443', ['apiKey' => getenv('OSG_KEY')]);
$gw->sendSms('+15550001111', 'hello');

$ok = OpenSimGateway::verifyWebhook(
    getenv('OSG_WEBHOOK_SECRET'),
    getallheaders(),
    file_get_contents('php://input')
);
```

## Rules the SDKs respect

- **`SEND_OUTCOME_UNKNOWN` is final for automation.** `retry()` raises / throws a
  409. A human must confirm first, because the SMS may already have been
  delivered. Do not build a retry loop around it.
- **No silent fallback.** An unavailable SIM answers `409 sim_unavailable`, an
  unsupported capability answers `501 capability_unsupported`. Never treat either
  as success.
- **Emergency numbers cannot be dialled remotely.** The server refuses before the
  dialler is involved; do not try to work around it.
- **Webhooks**: verify the signature *and* the timestamp (300 s window) *and*
  remember `X-OSG-Delivery`. A valid signature alone is replayable.

## Verifying the signature by hand

```bash
printf '%s.%s' "$TS" "$BODY" | openssl dgst -sha256 -hmac "$SECRET" | awk '{print $2}'
```

must equal the `v1=` value of `X-OSG-Signature` for the same `t=`.
