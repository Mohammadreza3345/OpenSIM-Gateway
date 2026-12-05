// OpenSIM Gateway — JavaScript client (Node 18+, Bun, Deno, modern browsers).
//
//   import { OpenSimGateway } from "./opensim-gateway.mjs";
//   const gw = new OpenSimGateway("http://127.0.0.1:8443", { apiKey: "osg_ab12_..." });
//   await gw.sendSms("+15550001111", "hello");
//
// No dependencies: global `fetch`, `crypto.subtle` for webhook verification.

export class GatewayError extends Error {
  constructor(status, code, message, field) {
    super(`${status} ${code}: ${message}`);
    this.name = "GatewayError";
    this.status = status;
    this.code = code;
    this.field = field;
  }
}

const REPLAY_WINDOW_SECONDS = 300;

export class OpenSimGateway {
  #baseUrl;
  #apiKey;
  #timeout;
  #cookie;
  #csrf;

  constructor(baseUrl, { apiKey = null, timeoutMs = 15000 } = {}) {
    this.#baseUrl = baseUrl.replace(/\/+$/, "") + "/api/v1";
    this.#apiKey = apiKey;
    this.#timeout = timeoutMs;
    this.#cookie = null;
    this.#csrf = null;
  }

  async #request(method, path, { body, query, raw = false, extraHeaders } = {}) {
    const url = new URL(this.#baseUrl + path);
    if (query) {
      for (const [key, value] of Object.entries(query)) {
        if (value !== undefined && value !== null) url.searchParams.set(key, String(value));
      }
    }
    const headers = { Accept: "application/json" };
    if (body !== undefined) headers["Content-Type"] = "application/json; charset=utf-8";
    if (this.#apiKey) headers.Authorization = `Bearer ${this.#apiKey}`;
    if (this.#cookie) headers.Cookie = this.#cookie;
    if (this.#cookie && this.#csrf && ["POST", "PATCH", "PUT", "DELETE"].includes(method)) {
      headers["X-OSG-CSRF"] = this.#csrf;
    }
    if (extraHeaders) Object.assign(headers, extraHeaders);

    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), this.#timeout);
    let response;
    try {
      response = await fetch(url, {
        method,
        headers,
        body: body === undefined ? undefined : JSON.stringify(body),
        signal: controller.signal,
      });
    } finally {
      clearTimeout(timer);
    }

    if (!response.ok) {
      let code = "http_error";
      let message = response.statusText;
      let field;
      try {
        const parsed = await response.json();
        const error = parsed.error ?? parsed;
        code = error.code ?? code;
        message = error.message ?? message;
        field = error.field;
      } catch {
        /* non-JSON error body */
      }
      throw new GatewayError(response.status, code, message, field);
    }
    if (raw) return new Uint8Array(await response.arrayBuffer());
    const text = await response.text();
    return text ? JSON.parse(text) : null;
  }

  // ------------------------------------------------------------------- auth

  /** Password login for the web-panel protocol. Stores the cookie and CSRF token. */
  async login(password) {
    const response = await fetch(`${this.#baseUrl}/auth/login`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ password }),
    });
    if (!response.ok) throw new GatewayError(response.status, "login_failed", "The password was rejected.");
    const setCookie = response.headers.get("set-cookie") ?? "";
    this.#cookie = setCookie.split(";")[0] || null;
    const body = await response.json();
    this.#csrf = body?.data?.csrf_token ?? null;
    return body;
  }

  async logout() {
    const result = await this.#request("POST", "/auth/logout");
    this.#cookie = null;
    this.#csrf = null;
    return result;
  }

  // ----------------------------------------------------------------- device

  health() {
    return this.#request("GET", "/health");
  }

  status() {
    return this.#request("GET", "/device/status");
  }

  /** What the phone can actually do. Check this before assuming a feature exists. */
  capabilities() {
    return this.#request("GET", "/device/capabilities");
  }

  diagnostics() {
    return this.#request("GET", "/device/diagnostics");
  }

  sims() {
    return this.#request("GET", "/device/sims");
  }

  // ---------------------------------------------------------------- message

  sendSms(to, message, { subscriptionId, idempotencyKey, templateId, variables } = {}) {
    const body = { to, message };
    if (subscriptionId !== undefined) body.sim = { subscription_id: subscriptionId };
    if (templateId) {
      body.template_id = templateId;
      body.variables = variables ?? {};
    }
    // Idempotency is a header: the gateway reads `Idempotency-Key`.
    const extraHeaders = idempotencyKey ? { "Idempotency-Key": idempotencyKey } : undefined;
    return this.#request("POST", "/sms/send", { body, extraHeaders });
  }

  sendBulk(messages) {
    return this.#request("POST", "/sms/bulk", { body: { messages } });
  }

  /** `scheduledAt` is epoch **milliseconds** and must be in the future. */
  scheduleSms(to, message, scheduledAt, { subscriptionId } = {}) {
    const body = { to, message, scheduled_at: scheduledAt };
    if (subscriptionId !== undefined) body.sim = { subscription_id: subscriptionId };
    return this.#request("POST", "/sms/schedule", { body });
  }

  messages({ limit = 50, offset = 0 } = {}) {
    return this.#request("GET", "/sms/inbox", { query: { limit, offset } });
  }

  message(messageId) {
    return this.#request("GET", `/sms/messages/${encodeURIComponent(messageId)}`);
  }

  queue() {
    return this.#request("GET", "/sms/queue");
  }

  cancel(messageId) {
    return this.#request("POST", `/sms/messages/${encodeURIComponent(messageId)}/cancel`);
  }

  /** Throws a 409 GatewayError for SEND_OUTCOME_UNKNOWN: resending could duplicate. */
  retry(messageId) {
    return this.#request("POST", `/sms/messages/${encodeURIComponent(messageId)}/retry`);
  }

  conversations({ limit = 50 } = {}) {
    return this.#request("GET", "/sms/conversations", { query: { limit } });
  }

  templates() {
    return this.#request("GET", "/sms/templates");
  }

  // ------------------------------------------------------------------ calls

  dial(to, { subscriptionId, speaker = false } = {}) {
    const body = { to, speaker };
    if (subscriptionId !== undefined) body.sim = { subscription_id: subscriptionId };
    return this.#request("POST", "/calls/dial", { body });
  }

  activeCalls() {
    return this.#request("GET", "/calls/active");
  }

  /** action: answer | reject | hangup | hold | resume | dtmf */
  callAction(callId, action, { digits } = {}) {
    const body = digits === undefined ? undefined : { digits };
    return this.#request("POST", `/calls/${encodeURIComponent(callId)}/${action}`, { body });
  }

  callHistory({ limit = 50, offset = 0 } = {}) {
    return this.#request("GET", "/calls/history", { query: { limit, offset } });
  }

  // --------------------------------------------------------------- settings

  settings() {
    return this.#request("GET", "/settings");
  }

  /** A flat `{key: value}` map. Only five keys are writable; the rest come back in `rejected`. */
  updateSettings(values) {
    return this.#request("PATCH", "/settings", { body: values });
  }

  statistics() {
    return this.#request("GET", "/statistics/overview");
  }

  contacts() {
    return this.#request("GET", "/contacts");
  }

  // ----------------------------------------------------------------- backup

  /**
   * Returns `{format, size_bytes, created_at, payload_base64}`. Store
   * `payload_base64` verbatim: it is the encrypted `OSGB1` envelope.
   */
  exportBackup(passphrase) {
    return this.#request("POST", "/backup/export", { body: { passphrase } });
  }

  restoreBackup(payloadBase64, passphrase) {
    return this.#request("POST", "/backup/restore", { body: { passphrase, payload_base64: payloadBase64 } });
  }
}

// ---------------------------------------------------------------- webhooks

/** The hex HMAC the gateway sends in `X-OSG-Signature`. */
export async function signBody(secret, timestamp, body) {
  const encoder = new TextEncoder();
  const key = await crypto.subtle.importKey(
    "raw",
    encoder.encode(secret),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const data = new Uint8Array([...encoder.encode(String(timestamp)), 0x2e, ...encoder.encode(body)]);
  const signature = await crypto.subtle.sign("HMAC", key, data);
  return [...new Uint8Array(signature)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

/**
 * Verify a delivery. Pass the raw body (string) and the request headers.
 * Remember `X-OSG-Delivery` after a successful check so a replay inside the
 * window cannot be processed twice.
 */
export async function verifyWebhook(secret, headers, body, { now, window = REPLAY_WINDOW_SECONDS } = {}) {
  const get = (name) => {
    if (typeof headers?.get === "function") return headers.get(name);
    const entry = Object.entries(headers ?? {}).find(([key]) => key.toLowerCase() === name.toLowerCase());
    return entry?.[1];
  };
  const header = get("x-osg-signature");
  if (!header) return false;
  const parts = {};
  for (const piece of header.split(",")) {
    const index = piece.indexOf("=");
    if (index > 0) parts[piece.slice(0, index).trim()] = piece.slice(index + 1).trim();
  }
  const timestamp = Number.parseInt(parts.t ?? "", 10);
  if (!Number.isFinite(timestamp) || !parts.v1) return false;
  const current = now ?? Math.floor(Date.now() / 1000);
  if (Math.abs(current - timestamp) > window) return false;
  const expected = await signBody(secret, timestamp, body);
  return timingSafeEqual(expected, parts.v1.toLowerCase());
}

function timingSafeEqual(a, b) {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i += 1) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}
