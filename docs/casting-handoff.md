# Stream Handoff, Local Proxy, and Cast Session Protocol

Phase 5 implements the phone-side handoff stack in `:core:proxy`, `:core:cast`,
and `:app-mobile` (foreground service/runtime). Discovery/pairing (Phase 6) and
the TV receiver UI/player (Phase 7) build on this protocol.

## Handoff planning (`:core:cast`)

`HandoffPlanner` decides between direct and proxy handoff for a `MediaStream`:

- **Direct**: http/https URL with no cookies and only safe headers
  (`Accept`, `Accept-Language`, `User-Agent`, `Referer`). The safe header subset
  is sent with the raw URL when the receiver supports headers.
- **Proxy**:
  - stream has captured cookies (`COOKIES_REQUIRED`);
  - headers include sensitive/custom keys such as `Authorization`, `Cookie`,
    `X-*` (`SENSITIVE_HEADERS`);
  - receiver cannot set headers and a header is needed
    (`RECEIVER_LACKS_HEADER_SUPPORT`);
  - proxy is forced or direct is disabled (`FORCE_PROXY`, `DIRECT_DISABLED`).
- **Unsupported**: empty/blob/non-http URLs (unresolved blob streams are not
  exposed for handoff).

## Local HTTP proxy (`:core:proxy`)

`LocalProxyServer` is a lightweight HTTP/1.1 server over `ServerSocket`:

- **Configuration** (`ProxyServerConfig`): bind address (default loopback
  `127.0.0.1`), port (0 = ephemeral), advertised host, 256-bit random token
  (`ProxyToken.generate`), route/header/connection/manifest limits.
- **Security**:
  - every request path is `/s/<token>/...`; token comparison is constant-time
    and invalid tokens get `403`;
  - only registered routes are served (no open proxy);
  - prefix routes (used by DASH) validate scheme/host/port and confine resolved
    paths to the registered base path (blocks `..` traversal);
  - GET/HEAD/OPTIONS only; body/header size caps; bounded route table; server
    stops on session end.
  - Phone runtime resolves the Wi-Fi site-local IPv4 via
    `LanAddressResolver` and binds only that address (falling back to loopback
    when no LAN interface is available), advertising it in proxy URLs.
- **Upstream fetch** (`HttpUrlConnectionUpstreamFetcher`): replays captured
  headers, `Cookie`, `User-Agent`, and `Referer`; supports `Range`/`If-Range`
  forwarding with `206`/`Content-Range` passthrough; streams bodies without
  buffering segments; adds CORS headers for browser clients.
- **Manifest rewriting**:
  - `HlsManifestRewriter` rewrites variant, rendition (`EXT-X-MEDIA`), key
    (`EXT-X-KEY`/`EXT-X-SESSION-KEY`), map (`EXT-X-MAP`), I-frame playlist, and
    segment URIs; variant/rendition URIs become recursive HLS playlist routes,
    keys/maps/segments become file relay routes. Non-playlist rendition content
    (e.g. WebVTT) is relayed unchanged.
  - `DashManifestRewriter` injects/rewrites root and nested `BaseURL` values and
    absolute `SegmentTemplate`/`SegmentURL` attributes to a proxy prefix route;
    relative templates naturally resolve through that prefix. The prefix route
    maps requested segments back onto the original base and forwards captured
    context.
- Manifests are fetched fresh on each request (live-friendly) with
  `Cache-Control: no-cache`.

## Cast transport protocol (`:core:cast`)

Protocol version `1`, JSON payloads, version header `X-WVC-Protocol`, bearer
auth `Authorization: Bearer <token>`:

| Endpoint | Method | Purpose |
| --- | --- | --- |
| `/api/v1/sessions` | `POST` | Create session from `CastSessionRequest`; returns `CastSessionAccepted` with `eventsPath` |
| `/api/v1/sessions/{id}` | `GET` | `CastSessionSnapshot` (media, handoff mode, queue, playback state) |
| `/api/v1/sessions/{id}` | `DELETE` | End session (`SessionEnded` event) |
| `/api/v1/sessions/{id}/commands` | `POST` | Submit `CastCommandEnvelope` (JSON command) |
| `/api/v1/sessions/{id}/events` | WebSocket | Server pushes `CastEvent` (session ready, command ack, playback update, ended, error); accepts `CastCommandEnvelope` frames |

- `CastJson` encodes/decodes session requests/snapshots, queue items, playback
  state, all commands (`Play`, `Pause`, `Seek`, `SetVolume`, `SetPlaybackRate`,
  `Stop`, `LoadMedia`, `EnqueueMedia`, `RemoveQueueItem`), envelopes, and events.
- `WebSocketProtocol`/`WebSocketConnection` implement RFC 6455 handshake
  (`Sec-WebSocket-Accept`), masked client frames/unmasked server frames,
  extended lengths, ping/pong, close, and payload limits.
- `CastControlServer` (receiver side) stores session snapshots, validates
  auth/protocol, dispatches commands to a `Listener`, publishes acks/playback
  updates/session-end events to event sockets, and supports per-session
  teardown. Built for Phase 7 TV app; tested over loopback with the client.
- `CastControlClient` (phone side) creates sessions, opens the WebSocket event
  stream, sends commands via HTTP or WebSocket, reads snapshots, and ends
  sessions.

## Phone session manager and foreground service

- `CastSessionManager` holds the active `CastSession` (`StateFlow`):
  - `startSession(stream, HandoffOptions, autoplay)` plans handoff; direct mode
    stores safe headers on the queue item, proxy mode registers the stream on
    `LocalProxyServer` and uses the proxy URL;
  - queue: `enqueue(stream)`, `selectQueueItem`, `next`, `previous`,
    `removeFromQueue` (cannot remove the currently playing item);
  - commands: `play`, `pause`, `seekTo`, `setVolume`, `setPlaybackRate`,
    `stopSession`, emitting sequenced `CastCommandEnvelope`s on `commands`;
  - `updatePlayback` applies receiver state updates; `sessionRequest()` builds
    the protocol request for the receiver client.
- `CastingRuntime` (`:app-mobile`) owns the proxy server lazily and the session
  manager; `startSession` starts `CastProxyService`, `stopSession` stops
  session/proxy/service.
- `CastProxyService` is a foreground service with type `connectedDevice`
  (`FOREGROUND_SERVICE_CONNECTED_DEVICE` + `CHANGE_NETWORK_STATE` permissions),
  low-importance "Casting session" notification with Open and Stop actions.
  The notification Stop action and service destruction stop the session and
  close the proxy.

## Network/security notes

- The local proxy is cleartext HTTP on the LAN by design (players/CDNs and
  Chromecast/ExoPlayer fetch plain URLs) and is protected by the unguessable
  per-session token embedded in paths, bind-scope selection, route allowlisting,
  and path confinement. The phone app manifest permits cleartext because the
  browser itself must load arbitrary `http://` sites; the proxy never exposes
  arbitrary URLs, only routes registered for the active session.
- The app manifest explicitly declares the foreground service type and only
  exports nothing from the casting service (`android:exported="false"`).
- Phase 7's TV receiver should add a matching network security config permitting
  cleartext only for local receiver→phone endpoints where platform support
  allows.

## Tests

- `:core:proxy`: 10 tests covering HLS/DASH rewriting, HLS master/media
  recursion, captured header/cookie/UA/Referer replay, Range relay, DASH prefix
  routing/traversal rejection, token auth, methods, and CORS preflight.
- `:core:cast`: 27 tests covering JSON protocol round trips, handoff planning,
  direct/proxy session start, queue/commands/state, WebSocket frame/handshake
  codec, loopback server↔client session creation, HTTP + WebSocket commands,
  playback events, session end, multi-session handling, and auth rejection.


## Paired TV relay and emulator bridge

- Casting to a paired native TV receiver prefers **direct handoff**: the TV fetches the
  manifest, keys, and media segments directly from the upstream URL. Captured headers,
  cookies, User-Agent, and Referer are sent to the TV in the session request and applied
  by ExoPlayer's HTTP data source, so most hotlink/session checks still work and video
  does not relay through the phone. If the receiver reports a playback error on a direct
  session, the phone automatically retries once in **proxy relay mode** (phone fetches
  and rewrites manifests/segments through tokenized local proxy URLs).
- Proxy URLs include format suffixes (`/index.m3u8`, `/manifest.mpd`) and the phone
  sends the matching Media3 MIME type so the TV selects the HLS/DASH media source.
- Browser-only request headers (`Range`, `Accept-Encoding`, `sec-fetch-*`, `sec-ch-*`)
  are stripped before proxying; `Cookie`, `Referer`, `User-Agent`, `Origin`, and
  custom auth headers are preserved.
- Two-emulator setup: the phone proxy binds `0.0.0.0`. When the paired receiver host
  is `10.0.2.2` (emulator host loopback), the phone advertises its proxy at
  `http://10.0.2.2:8766`. Forward that host port to the phone emulator:

```bash
adb -s <phone-emulator> forward tcp:8766 tcp:8766
adb -s <tv-emulator> forward tcp:8765 tcp:8765
```

On a real phone + TV on the same LAN, no port forwarding is needed; the phone
advertises its Wi-Fi IP and an ephemeral proxy port.
