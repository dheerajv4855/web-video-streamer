# ADR 0002: v1 casting scope and phone ↔ receiver transport

- Status: Accepted
- Date: 2026-12-22
- Phase: 0 (Decisions & Spikes)

## Context

The phone browser must hand detected streams to a TV/Chromecast with optional
captured headers/cookies/UA and playback controls. We need a v1 scope that one
small team can ship and test across devices, without precluding future
protocols.

Options for receivers:

- Custom Android TV app (`:app-tv`, Media3/ExoPlayer)
- Chromecast via Google Cast SDK (Cast Connect / CAF receiver)
- DLNA/UPnP, Roku, Fire TV, Samsung Tizen, LG webOS

Options for phone ↔ receiver transport:

- LAN HTTP/JSON control + WebSocket events
- Cast SDK messaging / Cast Connect only
- Custom binary protocol

## Decision

1. **v1 receiver scope**: custom **Android TV receiver app** + **Chromecast via
   the Cast SDK**. Defer DLNA/UPnP, Roku, Samsung, LG, Fire TV, and other
   platforms to the backlog and keep them behind `:core:cast`.
2. **Discovery**: NSD/mDNS service `_wvc._tcp` plus UDP broadcast fallback and
   manual IP entry. Pairing uses a QR code/short-lived challenge exchanged for
   a persisted device token; each session gets a per-session bearer token.
3. **Transport**: HTTP/1.1 JSON control API on the local network for session
   setup and commands, plus a WebSocket channel for bidirectional playback
   state/commands. All payloads carry protocol version. Cleartext HTTP is
   restricted to local-network destinations via network security config;
   control traffic uses the per-session token.
4. **Media delivery**:
   - **Direct handoff** first (send raw URL + minimal required headers when the
     receiver can fetch it). This minimizes phone battery/bandwidth.
   - **Local proxy fallback** in `:core:proxy`: authenticated local HTTP proxy
     fetches with captured headers/cookies/Referer/UA, rewrites manifests when
     needed, and relays segments only for the active session.
   - A foreground service (appropriate Android service type) owns the proxy and
     session lifetime.
5. **Chromecast path**: map sessions to the Cast SDK in Phase 8; use Default
   Media Receiver for directly fetchable URLs and evaluate a custom CAF
   receiver / Cast Connect bridge for header- or proxy-dependent streams.
   Chromecast does not need to reimplement the full local discovery protocol if
   the Cast SDK session API covers the device.

## Consequences

- Positive: full control over Media3 playback, subtitles, headers, and proxy on
  Android TV; Cast SDK covers Chromecast; direct handoff keeps common cases
  cheap; protocols are isolated in `:core:cast` / `:core:proxy`.
- Negative / accepted: pairing/security and local network permissions must be
  handled (Android 13+ `NEARBY_WIFI_DEVICES`, foreground service types);
  Chromecast header/proxy support is a Phase 8 risk to validate; each future
  receiver platform will need its own adapter and device test pass.
- Deferred: DLNA, Roku, Fire TV, Samsung/LG, downloads, DRM proxy, SSAI
  ad-skipping remain backlog items.
