# ADR 0004: Chromecast receiver strategy (Default Media Receiver, custom CAF, Cast Connect)

- Status: Accepted
- Date: 2026-12-22
- Phase: 8 (Chromecast)

## Context

The phone app must cast detected streams to Chromecast devices and to Android
TV receivers that expose the Cast protocol. Three receiver paths are possible:

1. **Default Media Receiver** (Cast app id `CC1AD845`): Google-provided
   receiver, no hosting, no custom code, no app registration/certification.
   It supports common progressive/audio containers and cannot accept custom
   HTTP headers; our phone proxy supplies captured headers/cookies/User-Agent/
   Referer in the URL instead. DASH is not supported by the default receiver.
2. **Custom CAF Web Receiver**: a web app hosted on HTTPS, registered in the
   Google Cast Developer Console to obtain an app id, maintained by us for
   player/UI/header/DRM behavior. Required for Chromecast DASH, custom header
   injection without a proxy, custom UI, and advanced DRM/license handling.
   Production custom receivers require Cast Console registration and adherence
   to Cast receiver policies; featured/partner integrations may additionally
   need Google review/certification. Hosting, CORS, HTTPS, and receiver
   lifecycle/maintenance become our responsibility.
3. **Cast Connect (Android TV)**: the existing `:app-tv` app registers as a
   Cast receiver using `play-services-cast-tv`. Senders use the normal Cast
   SDK; Cast Connect launches/controls the Android TV app and passes media
   load/command messages. It requires no hosted web app; a Cast Console app
   with Cast Connect enabled and an app id is required. The TV app's ExoPlayer
   handles HLS/DASH/MP4, headers via custom data, subtitles, queueing, and
   playback status.

## Decision

- **Phone**: integrate Google Cast SDK (`play-services-cast-framework`) with
  `CastOptionsProvider` (receiver app id from `chromecast_receiver_app_id`,
  default `CC1AD845`), a Cast button (`CastButtonFactory`/`MediaRouteButton`),
  session lifecycle tracking, and `ChromecastManager` controls.
- **Mapping**: `ChromecastMediaMapper` chooses the target:
  - `DEFAULT_MEDIA_RECEIVER`: progressive/audio/HLS streams; if captured
    headers/cookies/UA/Referer exist, register the stream on the local
    authenticated proxy and send the proxy URL (DMR cannot set headers).
  - `CUSTOM_CAF_RECEIVER`: selected when the configured receiver app id is
    neither the default nor Cast Connect; supports all stream types including
    DASH, using the proxy when headers are required.
  - `CAST_CONNECT`: selected when the configured receiver app id matches
    `cast_connect_app_id`; sends the raw URL plus captured headers in
    `MediaInfo.customData` for the TV bridge (no proxy needed).
  - DASH with the default receiver is reported as unsupported with a clear
    reason (custom receiver or Cast Connect required).
- **TV**: implement a **Cast Connect bridge** in `:app-tv`
  (`CastConnectBridge` + `CastConnectOptionsProvider`) instead of a hosted CAF
  app for v1. It maps Cast loads/commands into `TvReceiverRuntime` external
  sessions and broadcasts playback status back through `MediaManager`.
- **Custom CAF receiver**: defer. Build it only when Chromecast DASH/DRM or
  non-proxy header injection becomes a hard requirement; at that point budget
  for HTTPS hosting, Cast Console registration, receiver policy compliance,
  and review/certification where applicable.

## Consequences

- No custom receiver hosting/certification is needed for the v1 Chromecast path
  when streams are DMR-compatible or served through the phone proxy.
- Chromecast DASH streams without a configured custom/Connect receiver fail
  with an explicit message rather than silently breaking.
- Cast Connect requires a real Cast Console app id configured in
  `app-tv`/`app-mobile` resources; the placeholder id skips Cast Connect
  initialization safely.
- Google Cast requires Google Play services on the phone; `ChromecastManager`
  degrades to `available = false` when Cast is unavailable.
- The proxy keeps the phone in a foreground service while a Chromecast session
  is active so proxy routes remain reachable.
