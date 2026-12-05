"use strict";

/**
 * OpenSIM Gateway credential.
 *
 * The gateway runs on the phone. `baseUrl` is `http://127.0.0.1:8443` when n8n
 * reaches it through `adb forward` or a tunnel, or `http://<phone-ip>:8443` with
 * `server.allow_lan` enabled (cleartext: see SECURITY_AUDIT.md S-1).
 */
class OpenSimGatewayApi {
  constructor() {
    this.name = "openSimGatewayApi";
    this.displayName = "OpenSIM Gateway API";
    this.documentationUrl = "https://github.com/opensim-gateway/opensim-gateway";
    this.properties = [
      {
        displayName: "Base URL",
        name: "baseUrl",
        type: "string",
        default: "http://127.0.0.1:8443",
        placeholder: "http://127.0.0.1:8443",
        required: true,
        description: "Origin of the gateway, without /api/v1.",
      },
      {
        displayName: "API Key",
        name: "apiKey",
        type: "string",
        typeOptions: { password: true },
        default: "",
        required: true,
        description:
          "An osg_<prefix>_<secret> key. Grant only the scopes the workflow needs (sms:send, sms:read, calls:control, device:read).",
      },
    ];

    this.authenticate = {
      type: "generic",
      properties: {
        headers: {
          Authorization: "=Bearer {{$credentials.apiKey}}",
        },
      },
    };

    this.test = {
      request: {
        baseURL: "={{$credentials.baseUrl}}/api/v1",
        url: "/device/status",
      },
    };
  }
}

module.exports = { OpenSimGatewayApi };
