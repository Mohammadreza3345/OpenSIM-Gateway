// Runtime smoke test for the JavaScript SDK.
//
// Runs the real client against a local server that implements the gateway's
// contract. It is NOT the real gateway: it proves transport, error mapping,
// timeout handling and webhook verification on the client side.
//
//   bun sdk/tests/smoke_test.mjs

import { GatewayError, OpenSimGateway, signBody, verifyWebhook } from "../javascript/opensim-gateway.mjs";

const API_KEY = "osg_test_secret";
const envelope = (data) => JSON.stringify({ success: true, data, meta: {} });
const failure = (code, message, status) =>
  JSON.stringify({ success: false, error: { code, message, http_status: status } });
const json = (body, status = 200) =>
  new Response(body, { status, headers: { "Content-Type": "application/json" } });

const server = Bun.serve({
  hostname: "127.0.0.1",
  port: 0,
  async fetch(request) {
    const url = new URL(request.url);
    if (url.pathname === "/api/v1/health") return json(envelope({ status: "ok" }));
    if (url.pathname === "/api/v1/slow") {
      await Bun.sleep(1500);
      return json(envelope({ status: "slow" }));
    }
    if (request.headers.get("Authorization") !== `Bearer ${API_KEY}`) {
      return json(failure("unauthorized", "Provide an API key.", 401), 401);
    }
    if (url.pathname === "/api/v1/device/status") {
      return json(envelope({ server_bind: "127.0.0.1:8443", tls_enabled: false, sandbox: true, sims: [] }));
    }
    if (url.pathname === "/api/v1/device/capabilities") {
      return json(envelope({ sandbox: true, can_send_sms: false, sim_count: 0, sip_supported: false }));
    }
    if (url.pathname === "/api/v1/sms/send" && request.method === "POST") {
      const payload = await request.json().catch(() => null);
      if (!payload || !payload.to || !payload.message) {
        return json(failure("validation_error", "message is required.", 422), 422);
      }
      return json(envelope({ id: "sms_test", status: "SANDBOXED", segments: 1, sandbox: true }), 202);
    }
    return json(failure("not_found", "Endpoint not found.", 404), 404);
  },
});

const base = `http://127.0.0.1:${server.port}`;
const failures = [];
function check(name, condition, detail = "") {
  if (condition) console.log(`PASS ${name}`);
  else {
    console.log(`FAIL ${name} ${detail}`);
    failures.push(name);
  }
}

try {
  const gw = new OpenSimGateway(base, { apiKey: API_KEY, timeoutMs: 5000 });
  check("authentication + device status", (await gw.status()).data.sims.length === 0);
  check("capabilities expose sandbox", (await gw.capabilities()).data.sandbox === true);

  const sent = await gw.sendSms("+15550001111", "hello", { idempotencyKey: "key-1" });
  check("sandbox send is labelled", sent.data.sandbox === true);
  check("sandbox status is SANDBOXED", sent.data.status === "SANDBOXED");

  try {
    await new OpenSimGateway(base, { apiKey: "osg_wrong_key" }).status();
    check("401 is raised", false, "no exception");
  } catch (error) {
    check("401 maps to GatewayError", error instanceof GatewayError && error.status === 401 && error.code === "unauthorized", String(error));
  }

  try {
    await gw.sendSms("+15550001111", "");
    check("422 is raised", false, "no exception");
  } catch (error) {
    check("422 maps to GatewayError", error instanceof GatewayError && error.status === 422, String(error));
  }

  // A dedicated slow server: the client must abort instead of hanging.
  const slowServer = Bun.serve({
    hostname: "127.0.0.1",
    port: 0,
    async fetch() {
      await Bun.sleep(1500);
      return json(envelope({ status: "slow" }));
    },
  });
  try {
    await new OpenSimGateway(`http://127.0.0.1:${slowServer.port}`, {
      apiKey: API_KEY,
      timeoutMs: 200,
    }).status();
    check("timeout aborts the request", false, "no exception");
  } catch (error) {
    check("timeout aborts the request", error.name === "AbortError" || /abort/i.test(String(error)), String(error));
  } finally {
    slowServer.stop(true);
  }

  const body = '{"type":"sms.received","data":{"from":"+15550001111"}}';
  const timestamp = Math.floor(Date.now() / 1000);
  const signature = await signBody("whsec_test", timestamp, body);
  const headers = { "X-OSG-Signature": `t=${timestamp},v1=${signature}` };
  check("webhook signature verifies", await verifyWebhook("whsec_test", headers, body, { now: timestamp }));
  check("stale webhook is rejected", !(await verifyWebhook("whsec_test", headers, body, { now: timestamp + 10_000 })));
  check(
    "tampered body is rejected",
    !(await verifyWebhook("whsec_test", headers, `${body} `, { now: timestamp })),
  );
} finally {
  server.stop(true);
}

console.log(`\n${failures.length} failure(s)`);
process.exit(failures.length === 0 ? 0 : 1);
