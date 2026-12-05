# Contributing to OpenSIM Gateway

Thanks for helping. This project has one unusual rule that matters more than any
style guide: **never fake a capability.**

## The honesty rule

If Android does not allow something, the code says so. Concretely:

- A capability the platform forbids must be reported as `capability_unsupported`
  in `/device/capabilities` and, where it is an endpoint, return HTTP `501`.
- No mock success, no `TODO`-driven stub that returns `200 OK`, no "demo mode"
  that pretends to send an SMS.
- A message that may or may not have been transmitted stays
  `SEND_OUTCOME_UNKNOWN` and is **never retried automatically**.
- Never log or persist message bodies, MACs or full phone numbers.

Pull requests that add simulated behaviour will be declined even if the tests
pass.

## Getting set up

Requirements: JDK 17, Android SDK platform 35 and build-tools 35.0.0.

```bash
echo "sdk.dir=$HOME/Android/sdk" > local.properties   # never commit this
./gradlew :app:assembleDebug
./gradlew testDebugUnitTest
```

Then read [`ARCHITECTURE.md`](ARCHITECTURE.md) and [`AGENTS.md`](AGENTS.md) for
the module boundaries. `gateway` must stay free of `android.*` imports — it is
the transport-neutral core and it is what the unit tests exercise.

## Before you open a PR

- `./gradlew testDebugUnitTest` passes.
- `./gradlew :app:assembleDebug` passes.
- If you touched a capability, update `CAPABILITIES.md`.
- If you changed an endpoint, update `docs/API.md` **and**
  `openapi/openapi.yaml`.
- New behaviour has a unit test in the module that owns it. Prefer a fake port
  over an Android dependency.

## Code style

- Kotlin official style, 4-space indent, trailing commas where the file uses
  them.
- No wildcard imports, no unused imports.
- Public API needs a short KDoc explaining *why*, not *what*.
- Comments and identifiers in English; user-facing strings in `strings.xml`
  (and `values-fa/strings.xml`).

## Commits

Conventional-ish and specific:

```
sms: refuse idempotency keys longer than 128 chars
api: return 501 for in-call controls when no InCallService is registered
docs: correct route count in capabilities table
```

One logical change per commit. Do not reformat unrelated files.

## Reporting bugs

Use the issue template. Include the Android version, phone model, the exact
endpoint or screen, and the response body. **Never paste real phone numbers,
message bodies or API keys** — redact them.

Security issues do not go in the issue tracker. See [`SECURITY.md`](SECURITY.md).

## License

By contributing you agree your work is licensed under GPL-3.0-or-later, the same
license as the project.
