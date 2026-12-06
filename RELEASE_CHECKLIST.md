# Release checklist

Current state: **not releasable yet** — the release APK is unsigned and has never
been installed on a device. This is the ordered list that changes that.

Legend: `[x]` done in this workspace · `[ ]` outstanding · `[~]` done but must be
repeated on the release candidate.

---

## 1. Code and tests

- [x] `gradle testDebugUnitTest` — 103 tests, 0 failures (94 gateway + 9 core)
- [x] `gradle :app:lintDebug` — 0 errors, 72 warnings (dependency-version nags)
- [x] `gradle :app:assembleDebug` — 60,310,424 B
- [x] `gradle :app:assembleRelease` — 2,808,951 B, R8 + shrinking on
- [x] No `TODO`/`FIXME` in shipped code paths that hide a fake success
- [~] Repeat all four after the last source change (the numbers above are from
      the final tree, but a signing config change will require a rebuild)
- [ ] Add an instrumented Room test that actually runs `MIGRATION_1_2` on a v1
      database (the only migration path that is compiled but never executed)
- [ ] Add a CI workflow that runs these four commands

## 2. Versioning and metadata

- [ ] Bump `versionCode` / `versionName` in `app/build.gradle.kts`
- [~] `CHANGELOG.md` has an entry for the release
- [ ] `BUILD_STATUS.md` updated with the numbers from the signed build
- [ ] `README.md` / `README.fa.md` screenshots match this build
- [ ] `openapi/openapi.yaml` matches the routes served (50 API + 19 admin)
- [ ] `DEVICE_COMPATIBILITY.md` lists the devices it was tested on

## 3. Signing

- [ ] Generate a keystore **outside the repository**:
      `keytool -genkeypair -v -keystore ~/.android/osg-release.jks -alias osg -keyalg RSA -keysize 4096 -validity 10000`
- [ ] Create `keystore.properties` **outside the repository** (or in a CI secret),
      with `storeFile`, `storePassword`, `keyAlias`, `keyPassword`
- [ ] Wire an optional `signingConfigs.release` in `app/build.gradle.kts` that
      reads that file when present and is skipped otherwise
- [ ] `.gitignore` covers `*.jks`, `*.keystore`, `keystore.properties`, `*.apk`, `*.aab`
- [ ] Confirm `git status` shows **no** secret and no `local.properties`
- [ ] Build a signed APK and a signed AAB
- [ ] `apksigner verify --print-certs app-release.apk` succeeds
- [ ] Install the **signed** APK, not the debug one, for the device pass

## 4. Security gate

- [ ] `SECURITY_AUDIT.md` findings S-2 … S-11 are still marked fixed
- [ ] S-1 (no TLS): either documented in the release notes, or `allow_lan`
      defaults to **off** and the setting warns about cleartext LAN traffic
- [ ] No debug logging of message bodies, tokens or keys in release builds
      (`Log.d` calls on the gateway path were removed; re-confirm with
      `grep -rn "Log\.[dvi]" app gateway`)
- [ ] `android:debuggable` is false, `android:allowBackup` is your intended value
- [ ] Exported components are only the ones required (activities with intent
      filters, the SMS receiver, the `InCallService` with `BIND_INCALL_SERVICE`)
- [ ] `USE_FULL_SCREEN_INTENT` is justified in the store listing
- [ ] A backup exported by this build restores on a clean install

## 5. Device pass

- [ ] Complete `REAL_DEVICE_TEST_PLAN.md` on at least one phone, including
      steps 22 (emergency numbers refused) and 30 (migration)
- [ ] Repeat on a second OEM if the app targets battery-restricted markets
- [ ] Record results in the sign-off table of that plan

## 6. Store / distribution

- [ ] Privacy policy (`PRIVACY.md`) matches what the app actually does: all data
      stays on the phone, no relay, no analytics
- [ ] SMS and call permissions each have a store-justification text
      (SMS role + dialer role are core to the product, not incidental)
- [ ] Listing states plainly: no MMS, no RCS, no two-sided call recording, no
      SIP/VoIP media, cellular calls only
- [ ] Data-safety form: nothing collected, nothing shared
- [ ] `NOTICE.md` lists every dependency licence (NanoHTTPD, NanoWSD, Compose,
      Room, kotlinx)

## 7. Post-release

- [ ] Tag `vX.Y.Z`; publish SHA-256 of the APK/AAB
- [ ] Keep the mapping file (`app/build/outputs/mapping/release/mapping.txt`)
      for crash de-obfuscation, out of the repository
- [ ] Open the issues this round deferred: instrumented Room test execution,
      accessibility pass, backup/restore UI, recordings screen, SQLCipher evaluation

---

## Blocking items (do not ship without these)

1. **Signing.** An unsigned APK cannot be installed on a real user's phone.
   Produce the release APK only with an owner-approved key outside the repo and
   verify it with `apksigner verify --print-certs` (see `INSTALLATION_GUIDE.md`).
2. **Device pass.** The `InCallService`, the incoming-call notification, the
   `SMS_DELIVER` receiver, the foreground service, the Android Keystore and a TLS
   handshake have never run on hardware.
3. **Migration execution.** `MigrationTest` compiles but has not been run; a
   failed migration on upgrade would be data loss. `DEVICE_TEST_REQUIRED`.
4. **TLS decision per deployment.** LAN mode now requires a certificate. Verify
   the fingerprint shown in Settings matches the client's trust store before
   exposing the port beyond loopback.
