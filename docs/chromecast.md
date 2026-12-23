# Chromecast (Cast SDK) & Cast Connect

Phase 8 adds Chromecast support on the phone and Cast Connect on the Android TV
receiver. See `docs/adr/0004-chromecast-receiver.md` for the receiver strategy
evaluation (Default Media Receiver vs custom CAF vs Cast Connect, hosting and
certification implications).

## Phone Cast SDK integration (`app-mobile`)

- Dependencies: `play-services-cast-framework` 23.0.0 + `mediarouter` 1.9.1.
- `ChromecastOptionsProvider` is registered in the manifest via
  `com.google.android.gms.cast.framework.OPTIONS_PROVIDER_CLASS_NAME` and
  configures the receiver application id from `R.string.chromecast_receiver_app_id`
  (default `CC1AD845`, the Default Media Receiver) with saved-session resume,
  reconnection service, and receiver stop on session end.
- `CastingRuntime` exposes a lazy `chromecast: ChromecastManager`, starts/stops
  the shared foreground service through `setChromecastActive`, and registers
  proxy streams through `registerProxyStream(stream)` (HLS/DASH/file routes on
  `LocalProxyServer`).
- `ChromecastManager`:
  - initializes `CastContext`, registers `SessionManagerListener<CastSession>`
    and tracks connecting/connected/suspended/ended lifecycle, reconnects to
    existing sessions, and attaches `RemoteMediaClient.Listener` for media
    status updates;
  - exposes `ChromecastState` (`StateFlow`): availability, connected,
    connecting, device name, session id, media title, playback status,
    position/duration, volume, error;
  - `castStream(stream)` uses `ChromecastMediaMapper` with the configured
    receiver app id and Cast Connect app id, registers the stream on the
    local proxy when headers/cookies/UA/Referer are present, builds
    `MediaInfo` (title, poster, stream type LIVE/BUFFERED, content type,
    duration, Cast Connect customData headers), and calls `RemoteMediaClient.load`;
  - controls: `togglePlayPause`, `seekBy`, `setVolume`/`volumeStep`,
    `stopPlayback`, `disconnect`, `reconnect`, `clearError`.
- `DevicesScreen` shows a Chromecast card with the Cast `MediaRouteButton`
  (Cast SDK device chooser), connection state, media title/status, play/pause,
  volume ±, stop cast, reconnect, and disconnect. It handles unavailable Play
  services gracefully.
- `MediaScreen` adds **Cast to Chromecast** per detected stream and shows the
  casting target or any Chromecast error.

### Stream mapping (`:core:cast` `ChromecastMediaMapper`)

- `DEFAULT_MEDIA_RECEIVER`: HLS/progressive/audio via raw URL when no headers
  are needed, otherwise via the phone proxy URL (`usesProxy = true`). DASH is
  rejected with a clear reason.
- `CUSTOM_CAF_RECEIVER`: any stream type (including DASH) with proxy for
  headers when needed; selected when the configured receiver app id is not the
  default receiver and not Cast Connect.
- `CAST_CONNECT`: raw URL plus captured headers (Cookie/User-Agent/Referer/
  custom headers) in `requestHeaders`, which `ChromecastManager` serializes into
  `MediaInfo.customData`; no proxy needed.
- Content-type resolution covers HLS (`application/vnd.apple.mpegurl`), DASH
  (`application/dash+xml`), MP4/WebM/MKV/MOV video types, MP3/M4A/AAC/OGG/WAV/
  FLAC audio types, unknown-type inference from MIME/extension, and live HLS.

## Android TV Cast Connect bridge (`app-tv`)

- Dependency `play-services-cast-tv` 21.1.1.
- `CastConnectOptionsProvider` is registered in the TV manifest via
  `com.google.android.gms.cast.tv.RECEIVER_OPTIONS_PROVIDER_CLASS_NAME` and
  builds `CastReceiverOptions` with `R.string.cast_connect_app_id` (placeholder
  `REPLACE_WITH_CAST_CONNECT_APP_ID`; bridge does not initialize when
  unconfigured).
- `CastConnectBridge` (initialized from `TvReceiverApplication`, handles
  launch intents from `MainActivity`):
  - initializes `CastReceiverContext` and `MediaManager`, starts the receiver,
    and installs media load/command callbacks;
  - `MediaLoadCommandCallback.onLoad` builds a `CastSessionRequest` via
    `CastConnectMapper` from `MediaInfo` (content URL/type/title/duration,
    headers parsed from `customData.headers` or flat string fields, text
    `MediaTrack`s mapped to sidecar subtitle tracks, autoplay/currentTime),
    calls `mediaManager.setDataFromLoad`, starts an external receiver session
    in `TvReceiverRuntime`, and returns the accepted load request;
  - `MediaCommandCallback` forwards play/pause/stop/play-again/seek/playback
    rate to the TV playback controller through `TvReceiverRuntime.dispatchCommand`;
  - observes `TvReceiverRuntime.playback` and updates media status
    (`playerState`, stream position, playback rate) via `MediaStatusModifier`
    and `broadcastMediaStatus`.
- `TvReceiverRuntime` gained external sessions (`startExternalSession`,
  `external` flag on `ReceiverSession`), a `playback` StateFlow, and
  `dispatchCommand` for Cast Connect while keeping the existing Cast Control
  server session path intact.

## Tests

- `:core:cast`: `ChromecastMediaMapperTest` (default receiver mapping, HLS/live
  and audio content types, proxy selection/rejection, DASH custom receiver,
  Cast Connect header custom data, unplayable types, unknown-type inference).
- `:app-tv`: `CastConnectMapperTest` (media type classification, nested/flat
  header parsing, session request building with subtitles, seek/rate command
  mapping) and existing playback error classifier tests.
