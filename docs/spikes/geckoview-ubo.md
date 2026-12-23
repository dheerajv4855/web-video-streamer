# Spike: GeckoView + uBlock Origin in a third-party app

Date: 2026-12-22

## Question

Can a third-party Android app embed GeckoView plus uBlock Origin (or a
uBO-compatible filter engine) and get usable ad blocking and media sniffing?

## Findings (desk spike)

- **Embedding is possible, but heavy.** GeckoView publishes Android artifacts
  from `maven.mozilla.org` (`org.mozilla.geckoview:geckoview`). The current
  `geckoview-*.aar` (162.0.20261218144139) is ~251 MB before app code/data and
  per-ABI splits. It brings its own Gecko engine and update cadence instead of
  using the device WebView.
- **Extensions must be bundled by the embedder.** GeckoView's documented
  extension path is built-in WebExtensions installed with
  `WebExtensionController.installBuiltIn` / `ensureBuiltIn` from APK assets
  (`Firefox Source Docs: Interacting with Web content`). There is no supported
  add-on-store/consumer flow for third-party embedders to install uBO.
- **uBO is a full Firefox/Chromium browser extension, not an embed SDK.**
  uBlock Origin is GPL-3.0 and depends on a broad WebExtension surface
  (`webRequest` blocking, storage, scripting/content scripts, browser UI/action
  integration, update paths). Bundling it means owning extension compatibility,
  API-parity gaps between GeckoView and Firefox desktop/Fenix, and GPL
  distribution obligations.
- **Media sniffing still needs app work.** GeckoView gives content scripts and
  native messaging, but the app would still need its own probe/hook layer and
  bridge mapping to recover manifests, MSE/blob sources, and headers — the
  same problem the WebView approach solves with `shouldInterceptRequest` +
  JavaScript bridge, already implemented in `:core:adblock`/`sniff`.
- **Maintenance burden.** The app would ship two browser stacks (Gecko on
  phone, WebView on TV/Chromecast flows), track Mozilla's rapid release
  channel, and absorb a much larger APK/download footprint.

## Decision

Do **not** adopt GeckoView + uBO for v1. Keep WebView + `adblock-rust`
(`docs/adr/0001-browser-engine.md`). Revisit only if Phase 9 site regression
shows WebView cosmetic/scriptlet blocking cannot meet the product bar and the
team is willing to own a GeckoView + bundled extension build and its ~250 MB
native footprint/licensing.

## If revisited

1. Prototype a minimal GeckoView activity with a bundled extension using
   `ensureBuiltIn` and native messaging.
2. Measure APK size, startup time, memory, and WebExtension API coverage
   against uBO's required APIs.
3. Resolve GPL-3.0 compliance and extension update strategy before shipping.
