# Test-only TLS fixture

`test-gateway.p12` is a throwaway self-signed RSA-2048 certificate created for
`TlsServerTest` only:

```bash
keytool -genkeypair -alias gateway-test -keyalg RSA -keysize 2048 -validity 3650 \
  -dname "CN=OpenSIM Gateway Test" -keystore test-gateway.p12 -storetype PKCS12 \
  -storepass test-only-password -keypass test-only-password
```

- Password: `test-only-password` (public, test-only).
- It is **not** a release key, is never bundled in the APK, and must not be used
  for anything but these tests.
- Production certificates are supplied by the owner; see `INSTALLATION_GUIDE.md`.
