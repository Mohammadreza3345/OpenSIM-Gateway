"""OpenSIM Gateway — Python client.

Standard library only (no `requests`), so it works on any Python 3.8+.

    from opensim_gateway import OpenSimGateway
    gw = OpenSimGateway("http://127.0.0.1:8443", api_key="osg_ab12_...")
    gw.send_sms("+15550001111", "hello")

A session (password) client speaks the web-panel protocol instead:

    gw = OpenSimGateway("http://127.0.0.1:8443")
    gw.login("your-admin-password")          # stores the cookie + CSRF token
    gw.settings()

Webhook receivers can verify signatures with `verify_webhook`.
"""

from __future__ import annotations

import hashlib
import hmac
import json
import time
import urllib.error
import urllib.parse
import urllib.request
from typing import Any, Dict, Iterable, List, Mapping, Optional, Tuple

__all__ = ["OpenSimGateway", "GatewayError", "verify_webhook", "sign_body"]

DEFAULT_TIMEOUT = 15.0
REPLAY_WINDOW_SECONDS = 300


class GatewayError(Exception):
    """A non-2xx answer from the gateway."""

    def __init__(self, status: int, code: str, message: str, field: Optional[str] = None):
        self.status = status
        self.code = code
        self.message = message
        self.field = field
        super().__init__(f"{status} {code}: {message}")


class OpenSimGateway:
    """Thin, explicit client. Every method returns the decoded JSON body."""

    def __init__(self, base_url: str, api_key: Optional[str] = None, timeout: float = DEFAULT_TIMEOUT):
        self.base_url = base_url.rstrip("/") + "/api/v1"
        self.api_key = api_key
        self.timeout = timeout
        self.session_cookie: Optional[str] = None
        self.csrf_token: Optional[str] = None

    # ------------------------------------------------------------- transport

    def _request(
        self,
        method: str,
        path: str,
        body: Optional[Mapping[str, Any]] = None,
        query: Optional[Mapping[str, Any]] = None,
        raw: bool = False,
        extra_headers: Optional[Mapping[str, str]] = None,
    ) -> Any:
        url = self.base_url + path
        if query:
            url += "?" + urllib.parse.urlencode({k: v for k, v in query.items() if v is not None})
        payload = None
        headers = {"Accept": "application/json"}
        if body is not None:
            payload = json.dumps(body).encode("utf-8")
            headers["Content-Type"] = "application/json; charset=utf-8"
        if self.api_key:
            headers["Authorization"] = "Bearer " + self.api_key
        if self.session_cookie:
            headers["Cookie"] = self.session_cookie
            # Mutations with a session need the CSRF header.
            if method in ("POST", "PATCH", "PUT", "DELETE") and self.csrf_token:
                headers["X-OSG-CSRF"] = self.csrf_token
        if extra_headers:
            headers.update(extra_headers)

        request = urllib.request.Request(url, data=payload, headers=headers, method=method)
        try:
            with urllib.request.urlopen(request, timeout=self.timeout) as response:
                data = response.read()
                if raw:
                    return data
                return json.loads(data.decode("utf-8")) if data else None
        except urllib.error.HTTPError as error:
            data = error.read()
            try:
                parsed = json.loads(data.decode("utf-8"))
                err = parsed.get("error", parsed)
                raise GatewayError(
                    error.code,
                    str(err.get("code", "http_error")),
                    str(err.get("message", error.reason)),
                    err.get("field"),
                ) from None
            except (ValueError, AttributeError):
                raise GatewayError(error.code, "http_error", error.reason or "request failed") from None

    # ------------------------------------------------------------------ auth

    def login(self, password: str) -> Dict[str, Any]:
        """Password login for the web-panel protocol (cookie + CSRF token)."""
        import http.client  # only used to read the Set-Cookie header

        payload = json.dumps({"password": password}).encode("utf-8")
        parsed_url = urllib.parse.urlparse(self.base_url)
        connection = http.client.HTTPConnection(parsed_url.hostname, parsed_url.port, timeout=self.timeout)
        connection.request(
            "POST",
            "/api/v1/auth/login",
            body=payload,
            headers={"Content-Type": "application/json"},
        )
        response = connection.getresponse()
        data = response.read()
        if response.status >= 400:
            connection.close()
            raise GatewayError(response.status, "login_failed", "The password was rejected.")
        cookie = response.getheader("Set-Cookie") or ""
        connection.close()
        self.session_cookie = cookie.split(";", 1)[0] if cookie else None
        body = json.loads(data.decode("utf-8"))
        self.csrf_token = (body.get("data") or {}).get("csrf_token")
        return body

    def logout(self) -> Dict[str, Any]:
        result = self._request("POST", "/auth/logout")
        self.session_cookie = None
        self.csrf_token = None
        return result

    # ---------------------------------------------------------------- device

    def health(self) -> Dict[str, Any]:
        return self._request("GET", "/health")

    def status(self) -> Dict[str, Any]:
        return self._request("GET", "/device/status")

    def capabilities(self) -> Dict[str, Any]:
        """What this phone can actually do. Read this before assuming a feature."""
        return self._request("GET", "/device/capabilities")

    def diagnostics(self) -> Dict[str, Any]:
        return self._request("GET", "/device/diagnostics")

    def sims(self) -> Dict[str, Any]:
        return self._request("GET", "/device/sims")

    # --------------------------------------------------------------- message

    def send_sms(
        self,
        to: str,
        message: str,
        subscription_id: Optional[int] = None,
        idempotency_key: Optional[str] = None,
        template_id: Optional[str] = None,
        variables: Optional[Mapping[str, str]] = None,
    ) -> Dict[str, Any]:
        body: Dict[str, Any] = {"to": to, "message": message}
        if subscription_id is not None:
            body["sim"] = {"subscription_id": subscription_id}
        if template_id:
            body["template_id"] = template_id
            body["variables"] = dict(variables or {})
        # Idempotency is a header, not a body field: the gateway reads
        # `Idempotency-Key` so that a retried HTTP request cannot double-send.
        headers = {"Idempotency-Key": idempotency_key} if idempotency_key else None
        return self._request("POST", "/sms/send", body, extra_headers=headers)

    def send_bulk(self, items: Iterable[Mapping[str, Any]]) -> Dict[str, Any]:
        return self._request("POST", "/sms/bulk", {"messages": list(items)})

    def schedule_sms(self, to: str, message: str, scheduled_at: int, subscription_id: Optional[int] = None) -> Dict[str, Any]:
        """`scheduled_at` is epoch **milliseconds** and must be in the future."""
        body: Dict[str, Any] = {"to": to, "message": message, "scheduled_at": scheduled_at}
        if subscription_id is not None:
            body["sim"] = {"subscription_id": subscription_id}
        return self._request("POST", "/sms/schedule", body)

    def messages(self, limit: int = 50, offset: int = 0) -> Dict[str, Any]:
        return self._request("GET", "/sms/inbox", query={"limit": limit, "offset": offset})

    def message(self, message_id: str) -> Dict[str, Any]:
        return self._request("GET", f"/sms/messages/{urllib.parse.quote(message_id)}")

    def queue(self) -> Dict[str, Any]:
        return self._request("GET", "/sms/queue")

    def cancel(self, message_id: str) -> Dict[str, Any]:
        return self._request("POST", f"/sms/messages/{urllib.parse.quote(message_id)}/cancel")

    def retry(self, message_id: str) -> Dict[str, Any]:
        """Refused with 409 for SEND_OUTCOME_UNKNOWN — resending could duplicate."""
        return self._request("POST", f"/sms/messages/{urllib.parse.quote(message_id)}/retry")

    def conversations(self, limit: int = 50) -> Dict[str, Any]:
        return self._request("GET", "/sms/conversations", query={"limit": limit})

    def templates(self) -> Dict[str, Any]:
        return self._request("GET", "/sms/templates")

    # ----------------------------------------------------------------- calls

    def dial(self, to: str, subscription_id: Optional[int] = None, speaker: bool = False) -> Dict[str, Any]:
        body: Dict[str, Any] = {"to": to, "speaker": speaker}
        if subscription_id is not None:
            body["sim"] = {"subscription_id": subscription_id}
        return self._request("POST", "/calls/dial", body)

    def active_calls(self) -> Dict[str, Any]:
        return self._request("GET", "/calls/active")

    def call_action(self, call_id: str, action: str, digits: Optional[str] = None) -> Dict[str, Any]:
        """action: answer | reject | hangup | hold | resume | dtmf."""
        body = {"digits": digits} if digits is not None else None
        return self._request("POST", f"/calls/{urllib.parse.quote(call_id)}/{action}", body)

    def call_history(self, limit: int = 50, offset: int = 0) -> Dict[str, Any]:
        return self._request("GET", "/calls/history", query={"limit": limit, "offset": offset})

    # -------------------------------------------------------------- settings

    def settings(self) -> Dict[str, Any]:
        return self._request("GET", "/settings")

    def update_settings(self, values: Mapping[str, Any]) -> Dict[str, Any]:
        """A flat `{key: value}` map. Only five keys are writable; the others
        come back in `rejected` with a reason."""
        return self._request("PATCH", "/settings", dict(values))

    def statistics(self) -> Dict[str, Any]:
        return self._request("GET", "/statistics/overview")

    def contacts(self) -> Dict[str, Any]:
        return self._request("GET", "/contacts")

    # ---------------------------------------------------------------- backup

    def export_backup(self, passphrase: str) -> Dict[str, Any]:
        """Returns `{format, size_bytes, created_at, payload_base64}`.

        Store `payload_base64` verbatim; it is the encrypted `OSGB1` envelope and
        cannot be read without the passphrase.
        """
        return self._request("POST", "/backup/export", {"passphrase": passphrase})

    def restore_backup(self, payload_base64: str, passphrase: str) -> Dict[str, Any]:
        return self._request(
            "POST",
            "/backup/restore",
            {"passphrase": passphrase, "payload_base64": payload_base64},
        )


# ------------------------------------------------------------------ webhooks


def sign_body(secret: str, timestamp: int, body: bytes | str) -> str:
    """The exact string the gateway sends in `X-OSG-Signature`."""
    raw = body if isinstance(body, bytes) else body.encode("utf-8")
    message = str(timestamp).encode("ascii") + b"." + raw
    return hmac.new(secret.encode("utf-8"), message, hashlib.sha256).hexdigest()


def verify_webhook(
    secret: str,
    headers: Mapping[str, str],
    body: bytes,
    now: Optional[int] = None,
    window: int = REPLAY_WINDOW_SECONDS,
) -> bool:
    """Verify a delivery.

    `headers` must be the *raw* request headers (case-insensitive lookup is done
    here). Rejects a stale timestamp, a missing header, and a wrong signature.
    Compare the result, then remember `X-OSG-Delivery` so a replay inside the
    window cannot be processed twice.
    """
    lowered = {key.lower(): value for key, value in headers.items()}
    header = lowered.get("x-osg-signature")
    if not header:
        return False
    parts = {}
    for piece in header.split(","):
        piece = piece.strip()
        if "=" in piece:
            name, _, value = piece.partition("=")
            parts[name.strip()] = value.strip()
    try:
        timestamp = int(parts.get("t", ""))
    except ValueError:
        return False
    provided = parts.get("v1")
    if not provided:
        return False
    current = int(time.time()) if now is None else int(now)
    if abs(current - timestamp) > window:
        return False
    expected = sign_body(secret, timestamp, body)
    return hmac.compare_digest(expected, provided.lower())
