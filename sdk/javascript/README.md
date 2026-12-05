# opensim-gateway (JavaScript)

```bash
npm install /path/to/repo/sdk/javascript
```

```js
import { OpenSimGateway } from "opensim-gateway";

const gw = new OpenSimGateway("http://127.0.0.1:8443", { apiKey: process.env.OSG_KEY });
const accepted = await gw.sendSms("+15550001111", "hello", { idempotencyKey: "order-1001" });
console.log(accepted.data.id);
```

Works on Node 18+, Bun, Deno and in browsers (the web panel origin must be the
gateway itself — cross-origin requests are rejected by design).

`verifyWebhook(secret, headers, rawBody)` checks the signature and the 300-second
replay window. Also de-duplicate on `X-OSG-Delivery`.

See `../README.md` for authentication, the full method list and the rules the
client keeps (no retry of `SEND_OUTCOME_UNKNOWN`, no emergency dialling).
