"use strict";

/**
 * OpenSIM Gateway node for n8n.
 *
 * Every operation maps to one documented API route. Two behaviours are
 * deliberate and must not be "fixed":
 *
 * - `SMS: Retry` fails with 409 when the previous outcome is unknown. The
 *   gateway refuses to duplicate a message that may already have been sent.
 * - A missing SIM or an unsupported capability fails with 409/501 instead of
 *   silently falling back.
 */
class OpenSimGateway {
  constructor() {
    this.description = {
      displayName: "OpenSIM Gateway",
      name: "openSimGateway",
      group: ["transform", "output"],
      version: 1,
      subtitle: '={{$parameter["operation"] + ": " + $parameter["resource"]}}',
      description: "Send SMS and control calls through your own Android phone",
      defaults: { name: "OpenSIM Gateway" },
      inputs: ["main"],
      outputs: ["main"],
      credentials: [{ name: "openSimGatewayApi", required: true }],
      properties: [
        {
          displayName: "Resource",
          name: "resource",
          type: "options",
          noDataExpression: true,
          default: "sms",
          options: [
            { name: "SMS", value: "sms" },
            { name: "Call", value: "call" },
            { name: "Device", value: "device" },
            { name: "Statistics", value: "statistics" },
          ],
        },

        // ------------------------------------------------------------- SMS
        {
          displayName: "Operation",
          name: "operation",
          type: "options",
          noDataExpression: true,
          displayOptions: { show: { resource: ["sms"] } },
          default: "send",
          options: [
            { name: "Send", value: "send", action: "Send an SMS" },
            { name: "Send Bulk", value: "sendBulk", action: "Send several SMS" },
            { name: "Schedule", value: "schedule", action: "Schedule an SMS" },
            { name: "Get Many", value: "getMany", action: "List messages" },
            { name: "Get", value: "get", action: "Get one message" },
            { name: "Cancel", value: "cancel", action: "Cancel a queued SMS" },
            { name: "Retry", value: "retry", action: "Retry a failed SMS" },
            { name: "Queue Status", value: "queue", action: "Read the send queue" },
          ],
        },
        {
          displayName: "To",
          name: "to",
          type: "string",
          required: true,
          default: "",
          placeholder: "+15550001111",
          displayOptions: { show: { resource: ["sms"], operation: ["send", "schedule"] } },
        },
        {
          displayName: "Message",
          name: "message",
          type: "string",
          typeOptions: { rows: 4 },
          required: true,
          default: "",
          displayOptions: { show: { resource: ["sms"], operation: ["send", "schedule"] } },
        },
        {
          displayName: "Subscription ID",
          name: "subscriptionId",
          type: "number",
          default: 0,
          description: "0 = let Android choose. A missing SIM fails with 409 instead of switching SIMs.",
          displayOptions: { show: { resource: ["sms"], operation: ["send", "schedule"] } },
        },
        {
          displayName: "Idempotency Key",
          name: "idempotencyKey",
          type: "string",
          default: "",
          description: "Send the same key twice and the original message is returned, not a duplicate.",
          displayOptions: { show: { resource: ["sms"], operation: ["send"] } },
        },
        {
          displayName: "Send At",
          name: "sendAt",
          type: "dateTime",
          required: true,
          default: "",
          displayOptions: { show: { resource: ["sms"], operation: ["schedule"] } },
        },
        {
          displayName: "Messages",
          name: "messages",
          type: "json",
          default: "[]",
          description: 'An array of {"to":"+1555…","message":"…"} objects.',
          displayOptions: { show: { resource: ["sms"], operation: ["sendBulk"] } },
        },
        {
          displayName: "Message ID",
          name: "messageId",
          type: "string",
          required: true,
          default: "",
          displayOptions: {
            show: { resource: ["sms"], operation: ["get", "cancel", "retry"] },
          },
        },
        {
          displayName: "Limit",
          name: "limit",
          type: "number",
          default: 50,
          typeOptions: { minValue: 1, maxValue: 500 },
          displayOptions: { show: { resource: ["sms"], operation: ["getMany"] } },
        },

        // ------------------------------------------------------------ Call
        {
          displayName: "Operation",
          name: "operation",
          type: "options",
          noDataExpression: true,
          displayOptions: { show: { resource: ["call"] } },
          default: "dial",
          options: [
            { name: "Dial", value: "dial", action: "Place a call" },
            { name: "Active Calls", value: "active", action: "List active calls" },
            { name: "History", value: "history", action: "List call history" },
          ],
        },
        {
          displayName: "Number",
          name: "to",
          type: "string",
          required: true,
          default: "",
          description: "Emergency numbers are refused by the gateway and cannot be overridden.",
          displayOptions: { show: { resource: ["call"], operation: ["dial"] } },
        },

        // ---------------------------------------------------------- Device
        {
          displayName: "Operation",
          name: "operation",
          type: "options",
          noDataExpression: true,
          displayOptions: { show: { resource: ["device"] } },
          default: "status",
          options: [
            { name: "Status", value: "status", action: "Read device status" },
            { name: "Capabilities", value: "capabilities", action: "Read what the phone supports" },
            { name: "Diagnostics", value: "diagnostics", action: "Read diagnostics" },
            { name: "SIMs", value: "sims", action: "List SIMs" },
          ],
        },
      ],
    };
  }

  async execute() {
    const items = this.getInputData();
    const credentials = await this.getCredentials("openSimGatewayApi");
    const baseUrl = String(credentials.baseUrl).replace(/\/+$/, "");
    const resource = this.getNodeParameter("resource", 0);
    const operation = this.getNodeParameter("operation", 0);

    const output = [];
    for (let index = 0; index < items.length; index += 1) {
      let method = "GET";
      let path = "/api/v1/health";
      let body;
      let extraHeaders;

      if (resource === "sms") {
        if (operation === "send") {
          method = "POST";
          path = "/api/v1/sms/send";
          body = {
            to: this.getNodeParameter("to", index),
            message: this.getNodeParameter("message", index),
          };
          const subscriptionId = this.getNodeParameter("subscriptionId", index, 0);
          if (subscriptionId > 0) body.sim = { subscription_id: subscriptionId };
          const idempotencyKey = this.getNodeParameter("idempotencyKey", index, "");
          // Idempotency is a request header, not a body field.
          if (idempotencyKey) extraHeaders = { "Idempotency-Key": idempotencyKey };
        } else if (operation === "sendBulk") {
          method = "POST";
          path = "/api/v1/sms/bulk";
          body = { messages: this.getNodeParameter("messages", index, []) };
        } else if (operation === "schedule") {
          method = "POST";
          path = "/api/v1/sms/schedule";
          body = {
            to: this.getNodeParameter("to", index),
            message: this.getNodeParameter("message", index),
            // The API expects epoch milliseconds.
            scheduled_at: new Date(this.getNodeParameter("sendAt", index)).getTime(),
          };
        } else if (operation === "getMany") {
          path = `/api/v1/sms/inbox?limit=${this.getNodeParameter("limit", index, 50)}`;
        } else if (operation === "get") {
          path = `/api/v1/sms/messages/${encodeURIComponent(this.getNodeParameter("messageId", index))}`;
        } else if (operation === "cancel") {
          method = "POST";
          path = `/api/v1/sms/messages/${encodeURIComponent(this.getNodeParameter("messageId", index))}/cancel`;
        } else if (operation === "retry") {
          method = "POST";
          path = `/api/v1/sms/messages/${encodeURIComponent(this.getNodeParameter("messageId", index))}/retry`;
        } else if (operation === "queue") {
          path = "/api/v1/sms/queue";
        }
      } else if (resource === "call") {
        if (operation === "dial") {
          method = "POST";
          path = "/api/v1/calls/dial";
          body = { to: this.getNodeParameter("to", index) };
        } else if (operation === "active") {
          path = "/api/v1/calls/active";
        } else if (operation === "history") {
          path = "/api/v1/calls/history";
        }
      } else if (resource === "device") {
        const routes = {
          status: "/api/v1/device/status",
          capabilities: "/api/v1/device/capabilities",
          diagnostics: "/api/v1/device/diagnostics",
          sims: "/api/v1/device/sims",
        };
        path = routes[operation] ?? routes.status;
      } else if (resource === "statistics") {
        path = "/api/v1/statistics/overview";
      }

      try {
        const response = await this.helpers.httpRequestWithAuthentication.call(
          this,
          "openSimGatewayApi",
          {
            method,
            url: `${baseUrl}${path}`,
            body,
            headers: extraHeaders,
            json: true,
            timeout: 20000,
          },
        );
        output.push({ json: response ?? {} });
      } catch (error) {
        // Surface the gateway's own machine-readable error, not a generic one.
        const status = error?.httpCode ?? error?.response?.status ?? 0;
        const payload = error?.response?.body ?? error?.error ?? {};
        const code = payload?.error?.code ?? payload?.code ?? "request_failed";
        const message = payload?.error?.message ?? payload?.message ?? error?.message ?? "request failed";
        throw new Error(`OpenSIM Gateway ${status} ${code}: ${message}`);
      }
    }
    return [output];
  }
}

module.exports = { OpenSimGateway };
