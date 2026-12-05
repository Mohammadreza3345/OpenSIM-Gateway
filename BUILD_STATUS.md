# Build status

**Last verified:** 2026-12-05, macOS (Apple Silicon), on the working tree that
includes the gateway hardening and the integration test suite.

This file records what was actually executed. Nothing is claimed here that was
not run. Details and failure analysis: [`TEST_REPORT.md`](TEST_REPORT.md).

## Verified in this workspace

| Check | Command | Result |
| --- | --- | --- |
| Unit + integration tests | `gradle testDebugUnitTest` | **PASS** — 103 tests, 10 suites, 0 failures |
| Lint | `gradle :app:lintDebug` | **PASS** — 0 errors, 72 warnings |
| Debug APK | `gradle :app:assembleDebug` | **PASS** — `app-debug.apk`, 60,310,424 B (57.5 MiB) |
| Release APK (unsigned) | `gradle :app:assembleRelease` | **PASS** — `app-release-unsigned.apk`, 2,808,951 B (2.68 MiB) |
| SDK syntax | `python3 -m py_compile`, `bun build` | **PASS** — Python, JS client and n8n node parse |
| OpenAPI document | `ruby -ryaml YAML.load_file` | **PASS** — 65 paths, valid YAML |

The release build confirms R8 and resource shrinking work: 57.5 MiB unminified
→ 2.68 MiB minified.

### Test suites actually executed

| Suite | Module | Tests |
| --- | --- | --- |
| `EmbeddedServerTest` | gateway | 18 |
| `PolicyTest` | gateway | 29 |
| `MessageQueueTest` | gateway | 15 |
| `WebhookTest` | gateway | 12 |
| `RouterTest` | gateway | 8 |
| `WebhookUrlValidatorTest` | gateway | 6 |
| `RateLimitAndThrottleTest` | gateway | 3 |
| `ApiKeyParsingTest` | gateway | 3 |
| `MessageStatusTest` | core:models | 5 |
| `PasswordHasherTest` | core:security | 4 |

`EmbeddedServerTest` and `WebhookTest` talk to **real sockets** on
`127.0.0.1` — a NanoHTTPD server under test and a raw HTTP receiver,
respectively — so routing, authentication middleware, origin guards, the body
limit, the WebSocket handshake, webhook signatures and retry backoff are
exercised on the production code path, not against mocks of it.

## Bugs this round found and fixed

| Where | Bug | How it was found |
| --- | --- | --- |
| `MessageQueueService` | `cancel()`/`retry()` resolved the job by message id instead of `job.messageId`, so `POST /sms/messages/{id}/cancel` always returned 404 | `MessageQueueTest` |
| `AndroidPorts.kt` | `callCapablePhoneAccounts` read without a `READ_PHONE_STATE` check | `lintDebug` (`MissingPermission`) |
| `OpenAPIRouteGuard` (server) | CORS allowed `*`/`null`; no `Host`/`Origin` check | security review; now `HttpGuard` + tests |
| WebSocket | broadcasts did not filter by scope | security review; now `requiredScopeFor` + test |
| `PATCH /settings` | any key was writable | security review; now `SettingsPolicy` + test |

## Not verified

- **No physical device and no emulator.** The APKs were never installed. No real
  SMS, call, `InCallService` interaction, incoming-call notification, foreground
  service survival, Keystore operation or browser session on a phone has been
  observed. `REAL_DEVICE_TEST_PLAN.md` is the script that closes this.
- **No instrumented (`androidTest`) run.** The Room-generated SQL is not executed
  by these tests; DAO *interfaces* are exercised through in-memory
  implementations. `MIGRATION_1_2` compiles and schema v2 is exported, but the
  migration has not run against a v1 database.
- **No load or soak test.** Concurrency is 20 requests, not a throughput number.
- **The Gradle wrapper was not exercised.** It could not download its
  distribution in this environment; a local Gradle 8.11.1 install was used. CI
  uses the wrapper.
- **Node on this machine is broken** (a Homebrew `simdjson` dylib is missing), so
  the JavaScript SDK and the n8n node were syntax-checked with Bun 1.4.2, not
  executed. PHP is not installed, so `php -l` could not run on the PHP SDK.

## Toolchain used

| Tool | Version |
| --- | --- |
| JDK | 17 (Homebrew `openjdk@17`) |
| Gradle | 8.11.1 (local install) |
| Android Gradle Plugin | 8.7.3 |
| Kotlin | 2.0.21 |
| KSP | 2.0.21-1.0.28 |
| compileSdk / targetSdk | 35 |
| minSdk | 29 |
| Build tools | 35.0.0 |
| Bun (JS syntax check only) | 1.4.2 |

## How to reproduce

```bash
export JAVA_HOME=/path/to/jdk-17
echo "sdk.dir=$HOME/Android/sdk" > local.properties

./gradlew testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:assembleDebug :app:assembleRelease
```

If the wrapper cannot reach `services.gradle.org`, install Gradle 8.11.1 locally
and run the same tasks with `gradle` — the build files do not depend on the
wrapper.

## Known gaps that are features, not bugs

`CAPABILITIES.md` and `FEATURE_MATRIX.md` are authoritative. In short: MMS, RCS,
two-sided call recording, SIP/VoIP media and the GSM↔SIP bridge are absent or
reported unsupported, and the API answers `capability_unsupported` / 501 rather
than faking success.
