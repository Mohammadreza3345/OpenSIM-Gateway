# Installation guide

This guide covers installing the debug/test APK, enabling HTTPS for local-network
access, and building a signed release. Commands are for macOS/Linux; Windows users
can use the same Gradle tasks from PowerShell.

## 1. What you need

- Android 10 (API 29) or newer. Target SDK is 35.
- For real SMS/calls: a device with a SIM and telephony hardware. For testing:
  any Wi-Fi tablet — Sandbox Mode works without a SIM.
- For building: JDK 17, Android SDK platform 35 and build-tools 35.0.0.

## 2. Install the test APK

The debug APK is signed with the standard Android debug key. It is for testing
only: it is `debuggable`, so anyone with the device can read its private data
with `run-as`.

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Package name: `com.opensim.gateway.debug` (the release package is
`com.opensim.gateway`).

Verify the file before installing:

```bash
export JAVA_HOME=/path/to/jdk-17
"$ANDROID_HOME/build-tools/35.0.0/apksigner" verify --print-certs app-debug.apk
sha256sum -c SHA256SUMS.txt
```

The release APK from a build without signing configuration is
`app-release-unsigned.apk`. **It is not installable**; `apksigner` reports
`DOES NOT VERIFY`. Do not distribute it as if it were.

## 3. First run

1. Set an administrator password of at least 10 characters. It protects the web
   panel and is stored as a PBKDF2 hash.
2. Skip or grant runtime permissions. Nothing in the app requires them to open;
   Sandbox Mode, the server, the panel and the API work with all of them denied.
3. Optionally set the default SMS app / dialer role — only needed for real
   messaging and in-call control.
4. Start the server. It binds to `127.0.0.1:8443` by default.

## 4. Sandbox Mode

Settings → Sandbox Mode. While it is on:

- every queued message is stored with status `SANDBOXED` and is never handed to
  `SmsManager`; the API response contains `"sandbox": true`;
- calls place a synthetic record (`outcome=SANDBOX`, `transport=SANDBOX`) and do
  not touch Telecom;
- the main screen shows a persistent `SANDBOX MODE` banner;
- webhooks, automations and API keys can still be exercised.

Turn it off before any real use. Synthetic rows are never rewritten to
`SENT`/`DELIVERED`.

## 5. HTTPS for local-network access

Plaintext LAN access is disabled by default. The server refuses to bind to
`0.0.0.0` unless a certificate is configured or the owner explicitly overrides it
in Settings (not exposed over the API).

### 5.1 Create a certificate (outside the repository)

```bash
keytool -genkeypair -alias osg-gateway -keyalg RSA -keysize 2048 -validity 825 \
  -dname "CN=opensim-gateway.local" \
  -keystore gateway.p12 -storetype PKCS12 \
  -storepass 'choose-a-strong-password' -keypass 'choose-a-strong-password'
```

A self-signed certificate produces a browser warning until you trust it. That is
expected: the APK deliberately ships **no** CA or private key. Options:

- Install the certificate as a user CA on the client devices that will connect
  (Android: Settings → Security → Encryption & credentials → Install a
  certificate → CA certificate). Only do this on devices you control.
- Or use a certificate issued by a CA you already trust.

### 5.2 Import it into the app

1. Copy `gateway.p12` to the device.
2. Settings → HTTPS / TLS → **Import certificate bundle** and pick the file.
3. Enter the key-store password and press **Save password and check certificate**.
   The password is stored through the Android Keystore; the app shows the
   SHA-256 fingerprint and any problem (missing key, expired certificate, wrong
   password).
4. Enable *Allow access from the local network* in Gateway and restart. The
   address becomes `https://<device-ip>:8443`.

The fingerprint shown in the app and in Diagnostics is the SHA-256 of the DER
certificate. Compare it out-of-band with the one on your clients:

```bash
openssl x509 -in cert.pem -noout -fingerprint -sha256
```

### 5.3 Trust requirements

- The client must trust the certificate chain; the gateway does not perform
  client-certificate authentication.
- Certificate pinning is the client's responsibility. The gateway exposes the
  fingerprint through `GET /api/v1/device/status` (`tls_fingerprint`) and in the
  diagnostics export so a client can pin it.
- A certificate that expires stops LAN startup with `tls_required`; renew it and
  re-import.
- `allow_insecure_lan` exists only in the app UI. It is intentionally **not** in
  `SettingsPolicy`, so a leaked settings API key cannot disable TLS.

## 6. Signing a release

Signing material never enters the repository. `.gitignore` excludes `*.jks`,
`*.keystore` and `keystore.properties`.

### 6.1 Create a key (once, keep a backup offline)

```bash
keytool -genkeypair -alias osg -keyalg RSA -keysize 4096 -validity 10000 \
  -keystore ~/secure/osg-release.jks -storetype JKS
```

Back up the keystore and its passwords offline. Losing them means you can never
update an installed release under the same package name.

### 6.2 Configure the build

Create `osg-signing.properties` **outside** the checkout (for example in its
parent directory, or point `OSG_SIGNING_PROPERTIES` at it):

```properties
storeFile=/Users/you/secure/osg-release.jks
keyAlias=osg
storePassword=...
keyPassword=...
```

Prefer environment variables in CI so passwords are not on disk:

```bash
export OSG_SIGNING_PROPERTIES=/secure/osg-signing.properties
export OSG_STORE_PASSWORD=...
export OSG_KEY_PASSWORD=...
./gradlew :app:assembleRelease
```

Without a configuration file the release build is unsigned by design.

### 6.3 Verify

```bash
"$ANDROID_HOME/build-tools/35.0.0/apksigner" verify --verbose --print-certs \
  app/build/outputs/apk/release/app-release.apk
sha256sum app/build/outputs/apk/release/app-release.apk > SHA256SUMS.txt
```

Record the signing certificate SHA-256 somewhere public; users can compare it
with future releases.

## 7. CI secrets

The workflows read `OSG_KEYSTORE_BASE64`, `OSG_STORE_PASSWORD`,
`OSG_KEY_PASSWORD` and optionally `OSG_KEY_ALIAS`. `release.yml` refuses to run
without the keystore and creates a **draft** GitHub Release; publishing is a
manual step.

## 8. Reverse proxy alternative

If you do not want to manage a certificate in the app, keep LAN mode off and
terminate TLS in front of `adb forward tcp:8443 tcp:8443` on a machine you
control (Caddy/nginx). The gateway then only ever speaks to loopback, and clients
reach the proxy over HTTPS.
