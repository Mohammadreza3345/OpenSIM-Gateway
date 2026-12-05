# Build status

**Last verified:** 2026-12-05, on macOS (Apple Silicon), against commit on `main`.

This file records what was actually executed for this tree. It deliberately does
not claim anything that was not run.

## Verified in this workspace

| Check | Command | Result |
| --- | --- | --- |
| Debug APK builds | `gradle :app:assembleDebug` | **PASS** — `app/build/outputs/apk/debug/app-debug.apk` (57 MB) |
| Unit tests | `gradle testDebugUnitTest` | **PASS** — 29 tests, 6 suites, 0 failures |
| Kotlin compilation, all modules | part of the build above | **PASS**, 0 warnings-as-errors failures |

Test suites actually executed:

| Suite | Tests |
| --- | --- |
| `core:security` PasswordHasherTest | 4 |
| `core:models` MessageStatusTest | 5 |
| `gateway` RouterTest | 8 |
| `gateway` RateLimitAndThrottleTest | 3 |
| `gateway` WebhookUrlValidatorTest | 6 |
| `gateway` ApiKeyParsingTest | 3 |

## Not verified

Be clear-eyed about these:

- **No physical device was available.** The APK was never installed, so nothing
  here is device-tested: no SMS was sent, no SIM was enumerated, no incoming SMS
  was received, no foreground service survived a real backgrounding, and the web
  panel was never loaded from a phone's browser.
- **No instrumented (androidTest) run.** No emulator was used either.
- **`lintDebug` was not run** in this session.
- **No release build.** `assembleRelease` needs your signing key; the release
  path (minify + shrink) is configured but unverified.
- **The Gradle wrapper was not exercised.** It failed to download the
  distribution during this session because the network timed out; the build used
  a local Gradle 8.11.1 install instead. CI uses the wrapper.
- **Only loopback networking was reasoned about, not exercised.** The embedded
  server, WebSocket upgrade and webhook delivery have no runtime test against a
  live socket yet; their pure logic (routing, scopes, rate limits, URL
  validation, key parsing) is unit-tested.

## Toolchain used

| Tool | Version |
| --- | --- |
| JDK | 17 (Homebrew `openjdk@17`) |
| Gradle | 8.11.1 |
| Android Gradle Plugin | 8.7.3 |
| Kotlin | 2.0.21 |
| KSP | 2.0.21-1.0.28 |
| compileSdk / targetSdk | 35 |
| minSdk | 29 |
| Build tools | 35.0.0 |

## How to reproduce

```bash
# JDK 17 required
export JAVA_HOME=/path/to/jdk-17
echo "sdk.dir=$HOME/Android/sdk" > local.properties

./gradlew :app:assembleDebug
./gradlew testDebugUnitTest
```

If the wrapper cannot reach `services.gradle.org`, install Gradle 8.11.1 locally
and run `gradle :app:assembleDebug` — the build files do not depend on the
wrapper.

## Known gaps that are features, not bugs

`CAPABILITIES.md` is the authoritative list. In short: InCallService controls,
MMS, cellular call recording, SIP and the GSM↔SIP bridge are not implemented.
The app and the API report them as unsupported rather than faking success.
