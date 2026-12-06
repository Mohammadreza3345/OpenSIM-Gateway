#!/usr/bin/env python3
"""Runtime smoke test for the Python SDK.

Runs the real SDK against a local HTTP server that implements the gateway's
contract (envelope, 401, 422, 202 with sandbox, slow endpoint). It is NOT the
real gateway: it proves the client's transport, error mapping and timeout
behaviour, not device behaviour.

    python3 sdk/tests/smoke_test.py
"""

import json
import os
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, HTTPServer

sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "python"))
import opensim_gateway as sdk  # noqa: E402


def envelope(data):
    return {"success": True, "data": data, "meta": {}}


def error(code, message, status):
    return {"success": False, "error": {"code": code, "message": message, "http_status": status}}


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def _send(self, status, payload):
        body = json.dumps(payload).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        try:
            self.wfile.write(body)
        except BrokenPipeError:
            # The timeout test intentionally abandons the connection.
            pass

    def _authorized(self):
        return self.headers.get("Authorization") == "Bearer osg_test_secret"

    def do_GET(self):
        if self.path.endswith("/health"):
            return self._send(200, envelope({"status": "ok"}))
        if self.path.endswith("/slow"):
            time.sleep(1.5)
            return self._send(200, envelope({"status": "slow"}))
        if not self._authorized():
            return self._send(401, error("unauthorized", "Provide an API key.", 401))
        if self.path.endswith("/device/status"):
            return self._send(200, envelope({
                "server_bind": "127.0.0.1:8443",
                "tls_enabled": False,
                "sandbox": True,
                "sims": [],
            }))
        if self.path.endswith("/device/capabilities"):
            return self._send(200, envelope({
                "sandbox": True,
                "can_send_sms": False,
                "sim_count": 0,
                "sip_supported": False,
            }))
        self._send(404, error("not_found", "Endpoint not found.", 404))

    def do_POST(self):
        length = int(self.headers.get("Content-Length", "0"))
        raw = self.rfile.read(length) if length else b"{}"
        if not self._authorized():
            return self._send(401, error("unauthorized", "Provide an API key.", 401))
        if self.path.endswith("/sms/send"):
            try:
                payload = json.loads(raw)
            except ValueError:
                return self._send(422, error("validation_error", "A JSON body is required.", 422))
            if "message" not in payload or "to" not in payload:
                return self._send(422, error("validation_error", "message is required.", 422))
            return self._send(202, envelope({
                "id": "sms_test",
                "status": "SANDBOXED",
                "segments": 1,
                "sandbox": True,
            }))
        self._send(404, error("not_found", "Endpoint not found.", 404))


def main():
    server = HTTPServer(("127.0.0.1", 0), Handler)
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    base = f"http://127.0.0.1:{server.server_address[1]}"
    failures = []

    def check(name, condition, detail=""):
        if condition:
            print(f"PASS {name}")
        else:
            print(f"FAIL {name} {detail}")
            failures.append(name)

    try:
        gw = sdk.OpenSimGateway(base, api_key="osg_test_secret", timeout=5)
        check("authentication + device status", gw.status()["data"]["sims"] == [])
        check("capabilities expose sandbox", gw.capabilities()["data"]["sandbox"] is True)

        sent = gw.send_sms("+15550001111", "hello", idempotency_key="key-1")
        check("sandbox send is labelled", sent["data"]["sandbox"] is True)
        check("sandbox status is SANDBOXED", sent["data"]["status"] == "SANDBOXED")

        try:
            sdk.OpenSimGateway(base, api_key="osg_wrong_key", timeout=5).status()
            check("401 is raised", False, "no exception")
        except sdk.GatewayError as error:
            check("401 maps to GatewayError", error.status == 401 and error.code == "unauthorized", str(error))

        try:
            gw._request("POST", "/sms/send", {"to": "x"})
            check("422 is raised", False, "no exception")
        except sdk.GatewayError as error:
            check("422 maps to GatewayError", error.status == 422 and error.code == "validation_error", str(error))

        try:
            sdk.OpenSimGateway(base, api_key="osg_test_secret", timeout=0.3)._request("GET", "/slow")
            check("timeout is raised", False, "no exception")
        except Exception as error:  # urllib raises URLError/socket.timeout
            check("timeout is raised", "timed out" in str(error).lower() or "timeout" in str(error).lower(), str(error))

        body = b'{"type":"sms.received","data":{"from":"+15550001111"}}'
        timestamp = int(time.time())
        signature = sdk.sign_body("whsec_test", timestamp, body)
        headers = {"X-OSG-Signature": f"t={timestamp},v1={signature}"}
        check("webhook signature verifies", sdk.verify_webhook("whsec_test", headers, body, now=timestamp))
        check("stale webhook is rejected",
              not sdk.verify_webhook("whsec_test", headers, body, now=timestamp + 10_000))
        check("tampered body is rejected",
              not sdk.verify_webhook("whsec_test", headers, body + b" ", now=timestamp))
    finally:
        server.shutdown()

    print(f"\n{len(failures)} failure(s)")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
