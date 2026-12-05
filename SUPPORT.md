# Support

This is a free, self-hosted project maintained in spare time. There is no SLA.

## Before asking

1. Read [`BUILD_STATUS.md`](BUILD_STATUS.md) — it lists what is verified and what
   is not.
2. Read [`CAPABILITIES.md`](CAPABILITIES.md) — if a feature is listed
   `unsupported` or `not implemented`, that is by design, not a bug.
3. Check `GET /api/v1/device/capabilities`. It tells you why something is
   unavailable: missing permission, missing role, or platform limitation.
4. Search existing issues.

## Where to ask

| Question | Where |
| --- | --- |
| Bug report | GitHub issue (bug template) |
| Feature request | GitHub issue (feature template) |
| Setup / usage question | GitHub Discussions |
| Security vulnerability | **Private** — see [`SECURITY.md`](SECURITY.md), never a public issue |

## What to include in a bug report

- App version (`/api/v1/device/version`), Android version and phone model.
- SIM count and whether the app holds the default-SMS role.
- The exact request: method, path, headers **with credentials removed**, body.
- The response body and status code.
- `adb logcat` lines from `com.opensim.gateway` around the failure, redacted.

## What not to send

- Real phone numbers, message bodies, API keys, webhook secrets.
- Screenshots containing other people's messages.
- "It doesn't work" without a log line.

## Response times

Best effort. A clear, reproducible report with logs usually gets an answer; a
report without them often does not.

## Paid support

None is offered. If you need a supported commercial product, this is not it.
