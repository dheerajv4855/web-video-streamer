# Ad Blocking Engine (`:core:adblock`)

Phase 2 implements a Brave-style blocker on top of
[`adblock-rust`](https://github.com/brave/adblock-rust) (crate `adblock` 0.14)
with a JNI bridge, a filter list manager, WebView integration, shields state,
and a Compose shields UI in `:app-mobile`.

## Native engine

- `core/adblock/rust` is a small `cdylib` crate (`wvc_adblock`) that wraps
  `adblock::Engine` in an `RwLock`. Concurrent WebView request checks take a
  read lock; loading lists/resources or deserializing takes a write lock.
- The engine retains loaded scriptlet/redirect resources across filter list
  reloads and deserialization, so resources only need to be loaded once at
  startup.
- Native methods exposed to Kotlin (`NativeAdBlockEngine`):
  - `nativeLoadFilterList` — rebuilds the engine from newline-joined lists.
  - `nativeLoadResources` — loads Brave/uBO scriptlet and redirect resources
    (bundled at `core/adblock/src/main/assets/adblock/resources.json`).
  - `nativeCheckNetworkRequest` — returns JSON with `blocked`, `important`,
    `exception`, and `rewritten_url` (`$removeparam`, etc.).
  - `nativeGetCosmeticResources` — returns hide selectors, procedural actions,
    exceptions, `generichide`, and the injected scriptlet script for a page.
  - `nativeHiddenClassIdSelectors` — resolves generic class/id selectors for
    the page's actual DOM classes/ids.
  - `nativeSerialize` / `nativeDeserialize` — compiled engine cache.
- `RustAdBlockEngine` parses the JSON with `org.json` and falls back to
  `UnavailableAdBlockEngine` (allow-all) if the JNI library cannot be loaded,
  so the app degrades gracefully instead of crashing.
- Gradle builds the library for all four Android ABIs via Cargo/NDK during
  `preBuild` (`cargoBuildNative*` + `copyNativeLib*`) and builds a host library
  for JVM unit tests (`cargoBuildAdblockHost`, wired into `Test` tasks).

## Filter list manager

- Defaults: EasyList, EasyPrivacy, uBlock Origin filters, and Brave
  first-party (`DefaultFilterLists`). Each ships with a compact offline
  bootstrap asset under `assets/adblock/filters/`.
- `FilterListManager`:
  - Loads cached lists or bundled assets, compiles enabled lists into the
    engine, and caches the serialized engine keyed by a SHA-256 of the rules.
  - Checks for updates via TTL (24h) or `force`; fetches with conditional
    `If-None-Match` / `If-Modified-Since` headers through
    `HttpUrlConnectionFilterListFetcher`.
  - Caches list text and metadata (ETag, Last-Modified, fetch time, rule count)
    in `FileFilterListCache`.
  - Supports enabling/disabling lists with persisted state and per-list errors;
    failed updates keep the previous cached rules.
- The runtime performs an initialization plus a stale-check update on a
  background `Dispatchers.IO` scope at app start.

## WebView request path

- `AdBlockWebViewClient` provides:
  - `shouldInterceptRequest`: classifies the request (`RequestTypeClassifier`)
    and calls `AdBlockController.evaluateNetworkRequest`; blocked requests
    receive an empty `WebResourceResponse`.
  - `shouldOverrideUrlLoading`: calls the navigation guard and applies
    `$removeparam`-style rewrites via `loadUrl`.
  - `onPageStarted`: computes the page injection script off the main thread
    (`Dispatchers.Default`) and evaluates it on the WebView.
  - `attach(webView)`: registers the JavaScript bridge (`wvcAdblock`) and sets
    `webViewClient`.
- `AdBlockRequestInterceptor` applies per-site shields settings before engine
  lookup, uses a bounded LRU decision cache (2048 entries, 5 minute TTL) keyed
  by URL/source host/request type/method, and records blocked counts on cache
  hits as well as misses. Cache entries are cleared when site settings or
  filter lists change.
- Calls happen on WebView's network thread; no engine lookup runs on the UI
  thread. The cosmetic script is built off-main-thread as noted above.

## Cosmetic filtering and scriptlets

- Cosmetic hide selectors are emitted as `{ display: none !important; }` rules
  and injected through a managed `<style id="wvc-adblock-style">` element.
- `PageInjectionScriptBuilder`:
  - Injects page-specific and generic selectors.
  - Scans page `[class]`/`[id]` values (bounded to 2000 each) and asks the
    `wvcAdblock` bridge for generic selectors on `DOMContentLoaded`, `load`,
    and after DOM mutations.
  - Uses a `MutationObserver` to preserve the style element and rescan SPA
    mutations with a debounce; reports newly hidden elements to the stats
    store.
  - Includes `injected_script` from the native engine (uBO `+js(...)` rules)
    when scriptlets are enabled.
- `ScriptletLibrary` adds first-party scriptlets (configurable per site):
  - `window.open` abuse suppression.
  - `alert`/`confirm`/`prompt` suppression.
  - `beforeunload`/`unload` handler suppression and redirect guard.
  - Anti-adblock stubs (`adsbygoogle`, `googletag`, `canRunAds`).
- Navigation guard blocks non-web schemes (`intent:`, `market:`, `tel:`,
  custom schemes) and ad-domain document/subdocument navigations from the
  engine; popups are blocked by the `window.open` scriptlet and WebView's
  default single-window configuration.

## Shields state and UI

- `SiteShieldsConfig`: master shields toggle (allowlist), block ads &
  trackers, cosmetic filtering, and scriptlets per site host.
- `SiteHost` normalizes URLs/hosts to a stable site key (lowercase, strips
  `www.`).
- Settings and stats are persisted in `SharedPreferences` (in-memory
  implementations are used for JVM tests).
- `BlockedStatsStore` tracks total and per-site blocked requests and hidden
  cosmetic elements.
- `app-mobile` exposes a Shields screen with per-site switches, blocked
  statistics, filter list enable/disable toggles, list update status, and the
  manual update button. The app initializes `AdBlockRuntime` in
  `ZapVideoStreamerApplication`.

## DNS/VPN filtering evaluation

An on-device DNS/VPN filter is **not** enabled in the MVP. It would require a
`VpnService` foreground service, a user consent flow, and DNS parsing/blocking;
benefits beyond the existing WebView engine are limited to non-browser app
traffic, which is outside this product's browser/caster scope. Keep it as an
opt-in backlog item rather than a default layer.

## Performance budget

- Cached network decisions are validated in unit tests to average well under
  1 ms per lookup over 10,000 calls (assertion threshold 1 ms).
- Native rule matching is covered by host JVM tests (200 lookups under a 5 s
  guard) and Rust unit tests.
- Heavy work (engine compilation, list updates, serialization, cosmetic
  resource lookup for page injection) runs on IO/Default dispatchers; the
  mutation scanner caps DOM scans at 2000 elements per type and debounces
  rescans to 150 ms.

## Tests

- Rust (`cargo test --manifest-path core/adblock/rust/Cargo.toml`): network
  rule matching, exceptions, `$important`, `$third-party`, `$removeparam`,
  cosmetic selectors/generichide, scriptlet injection, serialization, bundled
  resources parsing.
- Kotlin/JVM (includes real JNI engine tests against the host library when
  built): `RustAdBlockEngineTest`, `RequestTypeClassifierTest`,
  `AdBlockDecisionCacheTest`, `AdBlockRequestInterceptorTest`,
  `AdBlockControllerTest`, `FilterListManagerTest`, `FileFilterListCacheTest`,
  `ShieldsSettingsStoreTest`, `SiteHostTest`, `PageInjectionScriptBuilderTest`.
