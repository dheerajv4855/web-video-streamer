# Release keystore

Release signing is configured through `keystore.properties` in the repository root
(see `keystore.properties.example`). The file and the keystore itself are git-ignored.

Create a keystore locally:

```sh
keytool -genkeypair -v \
  -keystore keystore/release.jks \
  -alias release \
  -keyalg RSA -keysize 4096 -validity 10000
```

Then copy `keystore.properties.example` to `keystore.properties` and fill in the
store/key passwords. In CI, provide the keystore and properties via secrets before
building a release artifact.

If `keystore.properties` is absent, release builds fall back to the debug signing
config so that `assembleRelease` and CI builds still work without secrets.
