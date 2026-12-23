# Security Review — Phase 9

Scope: local proxy auth, token storage, cleartext/cert handling, diagnostics privacy.

## Local proxy auth

- Cast control server issues single-use pairing tickets and per-device persistent
  tokens; `CastControlServer` validates a master token or a paired device token on
  every control request. Revoking a device invalidates its token.
- Proxy URLs use unguessable per-resource tokens (`ProxyToken`), not raw upstream
  URLs; tokens are bound to registered resources and released when the session ends.
- Proxy binds to the LAN IPv4 address (or loopback fallback) and only relays
  registered resources — it is not an open forward proxy.
- Cleartext HTTP is required on the LAN (`usesCleartextTraffic="true"` in both apps)
  and is limited to local discovery/pairing/proxy control; upstream requests keep
  HTTPS validation (default `HttpURLConnection` trust store, no custom trust manager).

## Token storage

- Paired receiver tokens (phone) and paired device tokens (TV) are stored in
  `EncryptedSharedPreferences` (AES-256-GCM values, AES-256-SIV keys via Android
  Keystore) through `core/cast/SecurePreferences.kt`. If encryption setup fails the
  code falls back to private `SharedPreferences` so pairing still works.
- `android:allowBackup="false"` on both apps prevents token extraction through
  cloud/adb backup.
- Tokens are redacted from structured logs by key name (`authorization`, `cookie`,
  `token`, `password`, `secret`, `api_key`, `private_key`).

## Cert handling and DRM

- No custom `X509TrustManager` or hostname verifier; certificate failures are not
  bypassed. Mixed content in WebView remains at WebView defaults.
- DRM streams are passed through to the TV/Chromecast; cleared streams are never
  decrypted by the app. Unsupported DRM fails with a user-facing message.
- Proxy TLS: upstream HTTPS is validated by the platform trust store; the local
  proxy hop is HTTP on the LAN only.

## Diagnostics privacy

- Structured logs are kept in memory (ring buffer) and written to logcat; sensitive
  fields are redacted centrally in `LogRedaction`.
- Crash reports and warning/error event files are stored locally only when the user
  opts in (Settings → Diagnostics). No analytics or upload endpoint exists; users
  can clear stored diagnostics.

## Review checklist

- [x] Control API requires auth; unauthenticated pairing/ping only returns discovery metadata.
- [x] Proxy is token-scoped and does not forward arbitrary URLs.
- [x] Tokens encrypted at rest; backups disabled.
- [x] No TLS validation bypass.
- [x] Diagnostics opt-in, local-only, redaction tested.
- [ ] Re-review on release build: `adb backup` attempt yields no token data; logcat
  audit during a proxy session contains no `Authorization`/`Cookie` values.
