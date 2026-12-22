# Web Video Caster (ad-free) — Implementation TODO

Goal: Android phone app (ad-blocked browser + media sniffer + caster) and Android TV receiver app.
MVP target: browse web pages in an embedded browser with Brave-level ad blocking, detect playable media (HLS/MP4/DASH), cast to Android TV and Chromecast.

Legend: `[ ]` = not started, `[x]` = done, `[~]` = in progress. Phase 0 must finish before committing to an architecture.

---

## Phase 0 — Decisions & Spikes (do first)

- [ ] Spike: Does GeckoView + uBlock Origin give usable ad blocking and media sniffing in a third-party app?
- [ ] Spike: WebView + `adblock-rust` + cosmetic/scriptlet injection — measure block rate on 10 real sites (news, streaming, embed-heavy)
- [ ] Spike: media detection coverage — `shouldInterceptRequest` vs JS hooks on `<video>`, `fetch`, XHR, MediaSource, `hls.js`/`dash.js`
- [ ] Decide browser engine: WebView + adblock-rust (default) | GeckoView + uBO | Chromium fork (only if justified)
- [ ] Decide v1 casting scope: Android TV custom receiver + Chromecast (Cast SDK). Defer DLNA/Roku/Samsung/LG/Fire TV
- [ ] Decide min/target SDK (suggest minSdk 26, target latest) and Kotlin/Compose stack
- [ ] Write ADR for browser engine + cast transport in `docs/adr/`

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

- [ ] Tabbed browser UI: tabs, address bar, back/forward, reload, home
- [ ] History, bookmarks, downloads, private/incognito mode
- [ ] Find-in-page, share, desktop-mode toggle, user-agent management
- [ ] Media playback inside browser: fullscreen video, orientation, PiP
- [ ] Download manager for direct media links (WorkManager foreground service)
- [ ] Settings screen: home page, search engine, site settings, adblock list controls
- [ ] Deep link handling (open http/https/m3u links with the app)
- [ ] Cookie/storage management per site (needed for authenticated streams)

## Phase 4 — Media Sniffing & Playlist Parsing

- [ ] `shouldInterceptRequest` sniffer: classify media by URL, content-type, extension (`.m3u8`, `.mpd`, `.mp4`, `.m4s`, `.webm`, `.mp3`, etc.)
- [ ] JS probe injection: enumerate `<video>`/`<audio>`/`<source>`, current video URL, poster, duration, titles
- [ ] Hook `fetch`/`XMLHttpRequest`/`MediaSource.addSourceBuffer` to capture manifest URLs and headers
- [ ] Handle `hls.js`/`dash.js`/Shaka player instances and `blob:` sources (recover underlying manifest)
- [ ] Media list UI: detected streams with title/source/type, refresh, filter out ad/tracker requests
- [ ] M3U/M3U8 parser: master vs media playlists, variants, audio/subtitle renditions, resolution/bandwidth
- [ ] HLS key handling: `EXT-X-KEY` (AES-128, SAMPLE-AES) detection; flag DRM/encrypted streams clearly
- [ ] DASH manifest basic parsing (segment templates, representations)
- [ ] Capture headers/cookies/Referer/UA per detected stream for replay on TV
- [ ] Subtitle extraction/conversion (WebVTT, SRT)
- [ ] Tests: sample pages/harness fixtures covering WebView interception, blob detection, playlist parsing

## Phase 5 — Stream Handoff & Local Proxy (`:core:proxy` / `:core:cast`)

- [ ] Design transport protocol between phone and receiver (HTTP + JSON control, WS or polling)
- [ ] Local HTTP proxy server: fetch stream with captured headers/cookies/UA, optional CORS bypass
- [ ] Manifest rewriting: rewrite segment/rendition URLs through proxy when headers are required
- [ ] Direct-handoff mode: send raw URL + headers when TV can fetch directly (lower battery/bandwidth)
- [ ] Proxy fallback mode: relay segments when direct fails (auth/CORS/geo)
- [ ] Foreground service with correct type (media playback / connectedDevice) + notification
- [ ] Session manager: cast queue, play/pause/seek/volume/stop commands from phone
- [ ] Handle local network security: cleartext local server config, auth token, bind scope

## Phase 6 — Device Discovery & Pairing

- [ ] NSD/mDNS + UDP broadcast discovery for Android TV receivers on LAN
- [ ] Manual IP entry fallback
- [ ] QR-code pairing flow (phone scans TV QR or vice versa), token-based trust, persisted paired devices
- [ ] Android 13+ `NEARBY_WIFI_DEVICES` / Android 12 `BLUETOOTH_*` permission handling
- [ ] TV device list UI on phone with online/offline status, reconnect logic

## Phase 7 — Android TV Receiver App (`:app-tv`)

- [ ] Leanback launcher entry, banner, D-pad navigation UI
- [ ] Connection screen: shows QR/pairing code, waiting state, paired devices
- [ ] Media3/ExoPlayer playback screen: HLS/DASH/MP4, adaptive resolution, buffering UI
- [ ] Remote control from phone: play/pause/seek, volume, stop, queue
- [ ] Subtitles: sidecar WebVTT/SRT loading, track selection, styling
- [ ] Error handling: network loss, 401/403, DRM-unsupported messaging, retry
- [ ] Widevine (L3/L1) handling — passthrough only; clearly fail DRM streams the app can't play
- [ ] TV settings: device name, auto-discovery on/off, allowed devices
- [ ] Keep app in foreground service while casting; reliable discovery listener

## Phase 8 — Chromecast (Cast SDK)

- [ ] Integrate Google Cast SDK on phone; Cast Connect / receiver registration for Android TV
- [ ] Implement Cast receiver app (CAF) or Cast Connect bridge
- [ ] Map detected stream + headers to cast requests (Default Media Receiver vs custom receiver)
- [ ] Handle cast session lifecycle, reconnect, volume, controls
- [ ] Evaluate whether custom receiver needs hosted web app + Google Cast certification

## Phase 9 — Hardening, Testing, QA

- [ ] Device matrix test: phone Android 10–15, Android TV (Google TV, AOSP TV), Chromecast
- [ ] Site test suite: 20+ sites (news, social/video embeds, sports, IPTV), record regressions
- [ ] Adblock regression tests: per-site block rate benchmarks + anti-adblock cases
- [ ] Battery/network profiling of proxy relay sessions
- [ ] Crash reporting / analytics (opt-in), structured logging
- [ ] Security review: local proxy auth, token storage (EncryptedSharedPreferences), cert handling
- [ ] Accessibility pass on both apps
- [ ] Localization scaffolding (strings externalized)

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
