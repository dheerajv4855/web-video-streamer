# ADR 0001: Browser engine — WebView + `adblock-rust` (cosmetic/scriptlet injection)

- Status: Accepted
- Date: 2026-12-22
- Phase: 0 (Decisions & Spikes)

## Context

The phone app needs Brave-level ad blocking and media sniffing inside an
embedded browser on Android 8+ (minSdk 26), with a small team and no browser
engineering staff. Options considered:

1. System **WebView** + `adblock-rust` (JNI) + cosmetic/scriptlet injection
2. **GeckoView** + bundled uBlock Origin (WebExtension)
3. Forked **Chromium** / custom browser build

## Spike evidence

- `WebView + adblock-rust` (`docs/spikes/adblock-rust-webview.md`): on 10 real
  sites (news, streaming, embed-heavy), the engine blocked **68.7%** of 5,140
  captured requests (news 73.6%, embed 83.2%, streaming 42.6%), using the same
  `adblock` 0.14 crate and default lists implemented in `:core:adblock`.
- `GeckoView + uBO` (`docs/spikes/geckoview-ubo.md`): current GeckoView AAR is
  ~251 MB; extensions must be bundled/installed by the embedder via
  `WebExtensionController`; uBO is a GPL-3.0 browser extension depending on a
  broad WebExtension surface, with no supported consumer embedding flow; media
  sniffing still needs a custom bridge; two browser stacks would have to be
  maintained.
- Chromium fork would require huge build infrastructure, security patch
  cadence, and store/compliance overhead; impractical for this team.
- `WebView` gives direct hooks we need: `shouldInterceptRequest`,
  `shouldOverrideUrlLoading`, `addJavascriptInterface`/`evaluateJavascript`,
  and Media3 playback integration. Media sniffing coverage was validated with a
  fixture (`docs/spikes/media-detection.md`): hybrid network + JS hooks is
  required regardless of engine (blob/MSE and player context are invisible to
  request interception alone).

## Decision

Use **Android WebView + `adblock-rust`** via a JNI wrapper as the v1 browser
engine. Implement ad blocking in `:core:adblock` (network rules, cosmetic CSS +
`MutationObserver`, scriptlet injection, navigation guards) and media detection
in `:core:sniff` using a hybrid network + JS-hook probe.

## Consequences

- Positive: small APK impact (system WebView), no browser fork to maintain,
  production-proven filter engine, straightforward Kotlin/Compose/Media3
  integration, media sniffing/proxy paths under our control.
- Negative / accepted risks: cosmetic and scriptlet blocking are best-effort
  and depend on WebView behavior/version; WebView updates follow the device;
  YouTube/in-stream SSAI/CSAI ads and DRM-protected services cannot be blocked
  at this layer and must be scoped out in product messaging.
- Escalation path: if Phase 9 site regressions show blocking is inadequate,
  evaluate a GeckoView + bundled extension build (budgeting its ~251 MB
  footprint, GPL-3.0 obligations, and extension maintenance) or a Chromium
  fork only with dedicated browser engineering capacity.
