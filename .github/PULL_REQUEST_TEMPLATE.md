## What this changes

<!-- One or two sentences. Link the issue if there is one. -->

## Why

<!-- The problem this solves. If it is a bug, what was the wrong behaviour? -->

## Honesty checklist

- [ ] No capability is simulated. Anything Android forbids still reports
      `capability_unsupported` / HTTP 501.
- [ ] `SEND_OUTCOME_UNKNOWN` is still never retried automatically.
- [ ] No message bodies, full phone numbers, API keys or MACs are logged.

## Verification

- [ ] `./gradlew testDebugUnitTest` passes
- [ ] `./gradlew :app:assembleDebug` passes
- [ ] Tested on a physical device (say which) — or state clearly that it was not

## Docs

- [ ] `CAPABILITIES.md` updated if a capability changed
- [ ] `docs/API.md` and `openapi/openapi.yaml` updated if an endpoint changed
- [ ] `CHANGELOG.md` updated under `[Unreleased]`

## Notes for reviewers

<!-- Trade-offs, follow-ups, anything you are unsure about. -->
