# ZapVideoStreamer (ad-free) — Implementation TODO

Goal: Android phone app (ad-blocked browser + media sniffer + caster) and Android TV receiver app.
MVP target: browse web pages in an embedded browser with Brave-level ad blocking, detect playable media (HLS/MP4/DASH), cast to Android TV and Chromecast.

Legend: `[ ]` = not started, `[x]` = done, `[~]` = in progress. Phase 0 must finish before committing to an architecture.

---

## Phase 0 — Decisions & Spikes (do first)

- [x] Spike: Does GeckoView + uBlock Origin give usable ad blocking and media sniffing in a third-party app?
- [x] Spike: WebView + `adblock-rust` + cosmetic/scriptlet injection — measure block rate on 10 real sites (news, streaming, embed-heavy)
- [x] Spike: media detection coverage — `shouldInterceptRequest` vs JS hooks on `<video>`, `fetch`, XHR, MediaSource, `hls.js`/`dash.js`
- [x] Decide browser engine: WebView + adblock-rust (default) | GeckoView + uBO | Chromium fork (only if justified)
- [x] Decide v1 casting scope: Android TV custom receiver + Chromecast (Cast SDK). Defer DLNA/Roku/Samsung/LG/Fire TV
- [x] Decide min/target SDK (suggest minSdk 26, target latest) and Kotlin/Compose stack
- [x] Write ADR for browser engine + cast transport in `docs/adr/`

## Phase 1 — Project Setup

- [x] Init Gradle monorepo: `:app-mobile`, `:app-tv`, `:core:adblock`, `:core:sniff`, `:core:playlist`, `:core:cast`, `:core:proxy`, `:core:common`
- [x] Kotlin 2.x, Jetpack Compose (mobile), Compose for TV (tv), Media3/ExoPlayer, Coroutines/Flow
- [x] Set up ktlint, detekt, unit test scaffolding, GitHub Actions CI (build + lint + tests)
- [x] Add dependency management (version catalog)
- [x] Define app IDs, signing config, release keystore placeholders
- [x] Write `docs/architecture.md` with module boundaries and data flow diagrams

## Phase 2 — Ad Blocking Engine (`:core:adblock`)

- [x] Integrate `adblock-rust` (JNI/FFI wrapper) with filter list loading (EasyList, EasyPrivacy, uBO filters, Brave-style lists)
- [x] Filter list manager: bundled defaults, update check, caching, enable/disable, per-site toggle
- [x] Network request blocking path for WebView (`shouldInterceptRequest` + engine lookup, cached decisions)
- [x] Cosmetic filtering: inject CSS hide rules and element selectors per page, handle SPA mutations (MutationObserver)
- [x] Scriptlet injection: anti-adblock circumvention, popup/redirect/dialog suppression, disable `window.open` abuse
- [x] Navigation guards: block redirects to ad domains, interstitials, intent/URL scheme popups
- [x] "Shields" UI: per-site settings (block ads/trackers, allowlist), blocked count stats
- [x] Optional second layer: on-device DNS/VPN filtering (evaluate, likely opt-in)
- [x] Unit tests: rule matching, cosmetic selector parsing, scriptlet behavior
- [x] Performance budget: blocking decisions must not stall main thread; measure per-page overhead

## Phase 3 — Browser Shell (`:app-mobile`)

- [x] Tabbed browser UI: tabs, address bar, back/forward, reload, home
- [x] History, bookmarks, downloads, private/incognito mode
- [x] Find-in-page, share, desktop-mode toggle, user-agent management
- [x] Media playback inside browser: fullscreen video, orientation, PiP
- [x] Download manager for direct media links (WorkManager foreground service)
- [x] Settings screen: home page, search engine, site settings, adblock list controls
- [x] Deep link handling (open http/https/m3u links with the app)
- [x] Cookie/storage management per site (needed for authenticated streams)

## Phase 4 — Media Sniffing & Playlist Parsing

- [x] `shouldInterceptRequest` sniffer: classify media by URL, content-type, extension (`.m3u8`, `.mpd`, `.mp4`, `.m4s`, `.webm`, `.mp3`, etc.)
- [x] JS probe injection: enumerate `<video>`/`<audio>`/`<source>`, current video URL, poster, duration, titles
- [x] Hook `fetch`/`XMLHttpRequest`/`MediaSource.addSourceBuffer` to capture manifest URLs and headers
- [x] Handle `hls.js`/`dash.js`/Shaka player instances and `blob:` sources (recover underlying manifest)
- [x] Media list UI: detected streams with title/source/type, refresh, filter out ad/tracker requests
- [x] M3U/M3U8 parser: master vs media playlists, variants, audio/subtitle renditions, resolution/bandwidth
- [x] HLS key handling: `EXT-X-KEY` (AES-128, SAMPLE-AES) detection; flag DRM/encrypted streams clearly
- [x] DASH manifest basic parsing (segment templates, representations)
- [x] Capture headers/cookies/Referer/UA per detected stream for replay on TV
- [x] Subtitle extraction/conversion (WebVTT, SRT)
- [x] Tests: sample pages/harness fixtures covering WebView interception, blob detection, playlist parsing

## Phase 5 — Stream Handoff & Local Proxy (`:core:proxy` / `:core:cast`)

- [x] Design transport protocol between phone and receiver (HTTP + JSON control, WS or polling)
- [x] Local HTTP proxy server: fetch stream with captured headers/cookies/UA, optional CORS bypass
- [x] Manifest rewriting: rewrite segment/rendition URLs through proxy when headers are required
- [x] Direct-handoff mode: send raw URL + headers when TV can fetch directly (lower battery/bandwidth)
- [x] Proxy fallback mode: relay segments when direct fails (auth/CORS/geo)
- [x] Foreground service with correct type (media playback / connectedDevice) + notification
- [x] Session manager: cast queue, play/pause/seek/volume/stop commands from phone
- [x] Handle local network security: cleartext local server config, auth token, bind scope

## Phase 6 — Device Discovery & Pairing

- [x] NSD/mDNS + UDP broadcast discovery for Android TV receivers on LAN
- [x] Manual IP entry fallback
- [x] QR-code pairing flow (phone scans TV QR or vice versa), token-based trust, persisted paired devices
- [x] Android 13+ `NEARBY_WIFI_DEVICES` / Android 12 `BLUETOOTH_*` permission handling
- [x] TV device list UI on phone with online/offline status, reconnect logic

## Phase 7 — Android TV Receiver App (`:app-tv`)

- [x] Leanback launcher entry, banner, D-pad navigation UI
- [x] Connection screen: shows QR/pairing code, waiting state, paired devices
- [x] Media3/ExoPlayer playback screen: HLS/DASH/MP4, adaptive resolution, buffering UI
- [x] Remote control from phone: play/pause/seek, volume, stop, queue
- [x] Subtitles: sidecar WebVTT/SRT loading, track selection, styling
- [x] Error handling: network loss, 401/403, DRM-unsupported messaging, retry
- [x] Widevine (L3/L1) handling — passthrough only; clearly fail DRM streams the app can't play
- [x] TV settings: device name, auto-discovery on/off, allowed devices
- [x] Keep app in foreground service while casting; reliable discovery listener

## Phase 8 — Chromecast (Cast SDK)

- [x] Integrate Google Cast SDK on phone; Cast Connect / receiver registration for Android TV
- [x] Implement Cast receiver app (CAF) or Cast Connect bridge
- [x] Map detected stream + headers to cast requests (Default Media Receiver vs custom receiver)
- [x] Handle cast session lifecycle, reconnect, volume, controls
- [x] Evaluate whether custom receiver needs hosted web app + Google Cast certification

## Phase 9 — Hardening, Testing, QA

- [~] Device matrix test: phone Android 10–15, Android TV (Google TV, AOSP TV), Chromecast — checklist in `docs/qa/device-matrix.md`; physical device runs pending
- [x] Site test suite: 20+ sites (news, social/video embeds, sports, IPTV), record regressions — `docs/qa/site-test-suite.md` + `sites.json`
- [x] Adblock regression tests: per-site block rate benchmarks + anti-adblock cases — `AdBlockRegressionTest`
- [~] Battery/network profiling of proxy relay sessions — `ProxyMetrics` instrumentation done, method/targets in `docs/qa/profiling.md`; device capture pending
- [x] Crash reporting / analytics (opt-in), structured logging — `AppDiagnostics`, `TvDiagnostics`, `StructuredLogger` (`docs/diagnostics.md`)
- [x] Security review: local proxy auth, token storage (EncryptedSharedPreferences), cert handling — `SecurePreferences`, `docs/security-review.md`
- [x] Accessibility pass on both apps — `ToggleRow` semantics, content descriptions, `docs/accessibility-localization.md`
- [x] Localization scaffolding (strings externalized) — notification/diagnostics strings moved to resources, `docs/accessibility-localization.md`

## Phase 10 — Release & Compliance

- [ ] Play Store policy check: ad-blocking disclosure, browser policies, permissions declarations
- [ ] Third-party licenses: adblock-rust, filter lists (CC/MPL terms), Chromium/GeckoView if used
- [ ] Trademark/branding check (do NOT use Brave name/logo)
- [ ] Privacy policy, data safety form (local-only processing story)
- [ ] Android TV requirements checklist: banner, leanback intent, no touchscreen requirement
- [ ] Store listing, screenshots, feature graphic, internal testing track
- [ ] Release signing + CI release pipeline

## Backlog / Later

- [ ] DLNA/UPnP renderer support
- [ ] Roku/Fire TV/Samsung/LG receiver integration
- [ ] Download/offline playback for HLS
- [ ] DRM stream support (Widevine proxy, requires license agreement)
- [ ] SSAI ad-skipping via manifest manipulation (research only)
- [ ] Sync history/bookmarks across devices
- [ ] iOS/desktop companion

## Known Risks / Constraints

- YouTube and in-stream video ads (SSAI/CSAI) cannot be blocked at browser level; scope product messaging accordingly
- Ad blocking is an arms race — budget continuous filter-list/site-fix maintenance
- DRM-protected services will not work; show a clear unsupported message
- WebView cosmetic/scriptlet blocking is best-effort; GeckoView+uBO or Chromium fork are the escalation paths
- Each additional TV platform multiplies integration/testing effort
