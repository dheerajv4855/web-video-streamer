# Architecture

Web Video Caster (ad-free) is a two-app Android system:

- **Phone app (`:app-mobile`)** — an embedded browser with network/cosmetic ad blocking,
  media sniffing, playlist parsing, and casting controls.
- **TV app (`:app-tv`)** — an Android TV receiver that discovers/accepts sessions from the
  phone and plays HLS/DASH/MP4 streams with Media3/ExoPlayer.

A future Chromecast path uses the same phone-side session/proxy logic with the Cast SDK.

> Status: Phase 1 scaffold. Engine choice (WebView + `adblock-rust` is the working
> default) and cast transport details are provisional until the Phase 0 spikes and ADRs
> are complete.

## Module boundaries

| Module | Type | Responsibility | Must not |
| --- | --- | --- | --- |
| `:app-mobile` | Android app | Compose browser shell, tabs/history/settings, UI for shields, sniffed media list, device discovery, cast session controls, foreground service hosting proxy/session. | Contain parsing, blocking, or protocol logic directly; those live in `:core:*`. |
| `:app-tv` | Android app | Leanback launcher entry, pairing/connection screen, D-pad Compose for TV UI, Media3 playback screen, remote-control handling. | Fetch browser content or parse filter lists. |
| `:core:common` | Kotlin/JVM | Shared models, result/error types, dispatcher abstractions, URL/logging utilities used by every other module. | Depend on Android APIs or any other project module. |
| `:core:adblock` | Android library | `adblock-rust` wrapper, filter list manager/updates, request blocking decisions, cosmetic filtering and scriptlet injection, navigation guards, blocker stats. | Own WebView lifecycle or browser UI. |
| `:core:sniff` | Android library | `shouldInterceptRequest` media classification, JS probe/hook payloads, detected stream extraction, captured headers/cookies/UA, subtitle extraction. | Decide playback target or render UI. |
| `:core:playlist` | Kotlin/JVM | M3U8 master/media parsing, variants/renditions, `EXT-X-KEY` detection, DASH manifest parsing, media stream models. | Perform network I/O or depend on Android. |
| `:core:proxy` | Android library | Local authenticated HTTP proxy, request replay with captured headers, HLS/DASH manifest and segment URL rewriting, Range relay, CORS bypass, LAN bind/token security. | Know about UI or Cast protocols. |
| `:core:cast` | Android library | Phone↔receiver transport protocol (HTTP/JSON + WebSocket), handoff planner, session manager and command queue, receiving-side control server, discovery/pairing primitives, Cast SDK bridge, token storage abstractions. | Encode media formats or embed a browser. |

### Dependency graph

```mermaid
graph TD
    mobile[:app-mobile]
    tv[:app-tv]
    adblock[:core:adblock]
    sniff[:core:sniff]
    playlist[:core:playlist]
    proxy[:core:proxy]
    cast[:core:cast]
    common[:core:common]

    mobile --> adblock
    mobile --> sniff
    mobile --> playlist
    mobile --> proxy
    mobile --> cast
    mobile --> common

    tv --> playlist
    tv --> cast
    tv --> common

    adblock --> common
    sniff --> common
    sniff --> playlist
    cast --> common
    cast --> playlist
    cast --> proxy
    proxy --> common
    playlist --> common
```

Dependencies point inward toward `:core:common`; no cycles are allowed. `:core:playlist`
and `:core:common` are pure Kotlin/JVM modules so manifest parsing and shared logic can be
unit-tested without Android.

## Data flow

### 1. Page load, ad blocking, and sniffing

```mermaid
sequenceDiagram
    participant UI as Mobile UI (WebView)
    participant AD as :core:adblock
    participant SN as :core:sniff
    participant WEB as Remote site

    UI->>AD: shouldInterceptRequest(request)
    AD->>AD: match network rules (cached decisions)
    alt blocked
        AD-->>UI: empty response (blocked)
    else allowed
        UI->>WEB: forward request
        WEB-->>UI: response
        UI->>SN: classify URL / Content-Type / extension
        SN-->>UI: detected media candidate (if any)
        SN->>SN: capture headers, cookies, UA, referer
    end
    UI->>AD: onPageStarted / document ready
    AD->>UI: inject CSS hide rules + scriptlets
    SN->>UI: inject media probe/hooks (video, fetch, XHR, MSE, hls.js/dash.js)
    UI-->>SN: JS bridge messages (candidate manifests/streams)
    SN-->>UI: merged detected media list (Flow)
```

Ad blocking runs before requests leave the device; sniffing runs on allowed requests and
JS bridge callbacks. Both engines return cached decisions so the WebView thread is never
blocked on rule evaluation.

### 2. Cast handoff (direct vs proxy)

```mermaid
flowchart LR
    A[User selects detected stream] --> B{Receiver can fetch directly?}
    B -- yes (headers optional/basic) --> C[Direct handoff: send URL + headers]
    B -- no (auth/CORS/geo/cookies) --> D[Start local proxy with auth token]
    D --> E[Rewrite manifest URLs through proxy]
    E --> F[Send proxy URL + session token to TV]
    C --> G[TV ExoPlayer plays stream]
    F --> G
    G --> H[Phone session manager: play/pause/seek/stop/volume]
```

- **Direct handoff** is preferred for battery/bandwidth efficiency.
- **Proxy fallback** relays manifests and segments when captured headers or cookies are
  required; the proxy binds to the LAN interface with a per-session auth token and is
  reachable only for the session lifetime.

### 3. Discovery, pairing, and playback session

```mermaid
sequenceDiagram
    participant P as Phone (:app-mobile)
    participant C as :core:cast
    participant T as TV (:app-tv)

    P->>C: discover receivers (NSD/mDNS + UDP broadcast)
    T-->>C: advertise receiver (name, address, port)
    C->>T: pairing request (token / QR challenge)
    T-->>C: trust established, device persisted
    C->>T: POST /session (media URL, headers, proxy token)
    T->>T: Media3/ExoPlayer prepare + play
    P->>C: control commands (play/pause/seek/volume/stop)
    C->>T: command channel (HTTP/WS)
    T-->>C: playback state events
```

### 4. TV playback

```mermaid
flowchart TD
    S[Session from phone] --> E[ExoPlayer Media3]
    E --> HLS[HLS / DASH / MP4]
    E --> SUB[Sidecar WebVTT/SRT subtitles]
    E --> ERR{Error?}
    ERR -- transient --> R[Retry / buffering UI]
    ERR -- 401/403/DRM --> M[Clear unsupported/error message to phone + TV]
```

## Concurrency

- UI is Jetpack Compose (mobile) and Compose for TV; state is exposed as
  `StateFlow`/`Flow` from session and sniffing layers.
- Blocking decisions, playlist parsing, proxy I/O, and discovery run on
  `Dispatchers.IO`; parsing of manifests is CPU-light and can stay on `Default`.
- `:core:common` provides dispatcher abstractions so modules are testable with
  `kotlinx-coroutines-test`.
- The local proxy uses a bounded worker pool and streams bodies; it never buffers full
  media segments in memory.

## Security and networking

- Local proxy binds to the LAN address only during an active session, requires a random
  per-session bearer token, and shuts down with the session.
- Cleartext local traffic is restricted via a network security config scoped to local
  addresses.
- Captured headers/cookies and pairing tokens are stored via `EncryptedSharedPreferences`
  (no secrets in logs or plain files).
- DRM-protected streams are surfaced as unsupported with an explicit message; no license
  bypass is attempted.

## Stack and build conventions

- Kotlin 2.5.x; AGP 9.5.x with built-in Kotlin; Gradle 9.6 with version catalog
  (`gradle/libs.versions.toml`).
- Compose BOM + Material 3 on phone; `androidx.tv:tv-material` on TV.
- Media3/ExoPlayer (HLS, DASH, UI, session) on both apps.
- `minSdk 26`, `compileSdk 37.2`, `targetSdk 37`.
- ktlint + detekt at `maxIssues: 0`; unit tests with JUnit4, Truth, Turbine, and
  coroutines-test. CI runs `./gradlew build ktlintCheck detekt`.
- Release signing is supplied via git-ignored `keystore.properties`; see
  `keystore/README.md`. Release builds fall back to debug signing when no keystore is
  present so CI stays green.

## Extension points

- `:core:adblock` engine interface will allow swapping WebView + `adblock-rust` for
  GeckoView/uBO or a Chromium fork if Phase 0 spikes justify it.
- `:core:cast` protocol models are transport-agnostic; the Cast SDK bridge wraps them for
  Chromecast and Cast Connect without changing sniffing or playlist code.
- Additional receivers (DLNA/Roku/Samsung/LG/Fire TV) are future modules and must not
  leak into core modules.
