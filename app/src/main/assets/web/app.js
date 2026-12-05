/* OpenSIM Gateway web panel.
 * Plain ES2020, no dependencies, no CDN. Talks to the same-origin /api/v1 API.
 */
(() => {
  "use strict";

  const state = { csrf: null };

  const $ = (sel) => document.querySelector(sel);
  const nav = $("#nav");

  const views = ["dashboard", "messages", "keys", "about"];

  function showView(name) {
    views.forEach((view) => {
      const el = document.getElementById(`${view}-view`);
      if (el) el.hidden = view !== name;
    });
    document.querySelectorAll("#nav button[data-view]").forEach((btn) => {
      btn.classList.toggle("active", btn.dataset.view === name);
    });
  }

  async function api(path, options = {}) {
    const headers = Object.assign(
      { "Content-Type": "application/json" },
      options.headers || {}
    );
    if (options.method && options.method !== "GET" && state.csrf) {
      headers["X-OSG-CSRF"] = state.csrf;
    }
    const response = await fetch(`/api/v1${path}`, {
      credentials: "same-origin",
      ...options,
      headers,
    });
    if (response.status === 401) {
      signedOut();
      throw new Error("Not signed in.");
    }
    const payload = await response.json().catch(() => ({}));
    if (!response.ok || payload.success === false) {
      const message = payload?.error?.message || `Request failed (${response.status})`;
      throw new Error(message);
    }
    return payload.data;
  }

  function signedOut() {
    state.csrf = null;
    nav.hidden = true;
    $("#login-view").hidden = false;
    views.forEach((view) => {
      const el = document.getElementById(`${view}-view`);
      if (el) el.hidden = true;
    });
  }

  async function signedIn() {
    nav.hidden = false;
    $("#login-view").hidden = true;
    try {
      const session = await api("/auth/session");
      state.csrf = session.csrf_token;
    } catch (_) {
      return;
    }
    showView("dashboard");
    await Promise.all([loadDashboard(), loadMessages(), loadKeys()]);
  }

  function stat(label, value) {
    const el = document.createElement("div");
    el.className = "stat";
    const l = document.createElement("div");
    l.className = "label";
    l.textContent = label;
    const v = document.createElement("div");
    v.className = "value";
    v.textContent = value;
    el.append(l, v);
    return el;
  }

  async function loadDashboard() {
    try {
      const status = await api("/device/status");
      const stats = await api("/statistics/overview");
      const grid = $("#stat-grid");
      grid.replaceChildren(
        stat("Server uptime", `${Math.round(status.server_uptime_seconds / 60)} min`),
        stat("Queue", status.queue_depth),
        stat("SIM cards", (status.sims || []).length),
        stat("Battery", status.battery_percent == null ? "?" : `${status.battery_percent}%`),
        stat("SMS sent 24h", stats.sms_outgoing_24h),
        stat("SMS failed 24h", stats.sms_failed_24h),
        stat("Delivery rate", `${Math.round((stats.delivery_rate || 0) * 100)}%`),
        stat("Calls 24h", stats.calls_24h)
      );

      const info = $("#server-info");
      info.replaceChildren();
      const rows = [
        ["Address", status.server_bind],
        ["Local network exposed", status.local_network_exposed ? "yes" : "no"],
        ["Requests served", status.requests_served],
        ["Active connections", status.active_connections],
        ["Network", status.network_type],
        ["Thermal", status.thermal_status || "unknown"],
        ["Default SMS app", status.is_default_sms_app ? "yes" : "no"],
        ["Default dialer", status.is_default_dialer ? "yes" : "no"],
      ];
      rows.forEach(([key, value]) => {
        const dt = document.createElement("dt");
        dt.textContent = key;
        const dd = document.createElement("dd");
        dd.textContent = String(value);
        info.append(dt, dd);
      });
    } catch (error) {
      console.warn(error);
    }
  }

  async function loadMessages() {
    try {
      const queue = await api("/sms/queue");
      $("#queue-line").textContent = `Queue depth: ${queue.depth} · ${queue.paused ? "paused" : "running"}`;
      const sent = await api("/sms/sent?limit=25");
      const rows = $("#message-rows");
      rows.replaceChildren();
      (sent.items || []).forEach((item) => {
        const tr = document.createElement("tr");
        const cells = [
          item.address || item.to || "—",
          item.status || "—",
          item.segments ?? "—",
          item.created_at ? new Date(item.created_at).toLocaleString() : "—",
        ];
        cells.forEach((value) => {
          const td = document.createElement("td");
          td.textContent = String(value);
          tr.append(td);
        });
        rows.append(tr);
      });
    } catch (error) {
      $("#queue-line").textContent = error.message;
    }
  }

  async function loadKeys() {
    try {
      const data = await api("/api-keys");
      const rows = $("#key-rows");
      rows.replaceChildren();
      (data.items || []).forEach((key) => {
        const tr = document.createElement("tr");
        const name = document.createElement("td");
        name.textContent = `osg_${key.prefix}_…`;
        const scopes = document.createElement("td");
        scopes.textContent = key.scopes;
        const stateCell = document.createElement("td");
        stateCell.textContent = key.revoked ? "revoked" : "active";
        const actions = document.createElement("td");
        if (!key.revoked) {
          const btn = document.createElement("button");
          btn.className = "link";
          btn.textContent = "Revoke";
          btn.addEventListener("click", async () => {
            try {
              await api(`/api-keys/${key.id}`, { method: "DELETE" });
              await loadKeys();
            } catch (error) {
              alert(error.message);
            }
          });
          actions.append(btn);
        }
        tr.append(name, scopes, stateCell, actions);
        rows.append(tr);
      });
    } catch (error) {
      console.warn(error);
    }
  }

  $("#login-form").addEventListener("submit", async (event) => {
    event.preventDefault();
    $("#login-error").textContent = "";
    try {
      await api("/auth/login", {
        method: "POST",
        body: JSON.stringify({ password: $("#password").value }),
      });
      $("#password").value = "";
      await signedIn();
    } catch (error) {
      $("#login-error").textContent = error.message;
    }
  });

  $("#logout").addEventListener("click", async () => {
    try {
      await api("/auth/logout", { method: "POST", body: "{}" });
    } catch (_) {
      /* ignore */
    }
    signedOut();
  });

  document.querySelectorAll("#nav button[data-view]").forEach((btn) => {
    btn.addEventListener("click", () => showView(btn.dataset.view));
  });

  $("#send-form").addEventListener("submit", async (event) => {
    event.preventDefault();
    $("#send-result").textContent = "";
    try {
      const data = await api("/sms/send", {
        method: "POST",
        headers: { "Idempotency-Key": crypto.randomUUID() },
        body: JSON.stringify({ to: $("#to").value, message: $("#message").value }),
      });
      $("#send-result").textContent = `Queued as ${data.id} (${data.status}, ${data.segments} segment(s)).`;
      $("#message").value = "";
      await loadMessages();
    } catch (error) {
      $("#send-result").textContent = error.message;
    }
  });

  $("#key-form").addEventListener("submit", async (event) => {
    event.preventDefault();
    const scopes = Array.from(document.querySelectorAll("input[name=scope]:checked")).map((i) => i.value);
    try {
      const data = await api("/api-keys", {
        method: "POST",
        body: JSON.stringify({ name: $("#key-name").value, scopes }),
      });
      const secret = $("#key-secret");
      secret.hidden = false;
      secret.textContent = `Copy this key now, it is shown only once:\n${data.api_key}`;
      await loadKeys();
    } catch (error) {
      $("#key-secret").hidden = false;
      $("#key-secret").textContent = error.message;
    }
  });

  // Resume an existing session when the panel is reloaded.
  api("/auth/session").then(signedIn).catch(signedOut);
})();
