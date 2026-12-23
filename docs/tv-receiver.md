# Android TV Receiver App (`:app-tv`)

Phase 7 turns `:app-tv` into a Leanback Android TV receiver built on the
Phase 5/6 casting primitives in `:core:cast`, `:core:proxy`, and Media3.

## App lifecycle, discovery, and foreground service

- `TvReceiverApplication` initializes `TvReceiverRuntime` at process start.
- `TvReceiverRuntime` owns:
  - `TvSettingsStore` (device name, auto-discovery toggle, stable receiver id);
  - `TvPairingStore` (`PairingPersistence` implementation persisting paired
    devices/allowed devices);
  - `PairingManager` (persistent receiver identity + rotating device tokens);
  - `CastControlServer` bound on `0.0.0.0:8765` (falls back to an ephemeral
    port if 8765 is busy) with a random master token and the pairing manager so
    paired phone tokens authenticate;
  - `NsdReceiverAdvertiser` (`_wvc._tcp.` with id/name/protocol/pairing TXT
    attributes) and `UdpDiscoveryResponder` (UDP broadcast port 47890), both
    restarted whenever device name/auto-discovery settings change.
  - a buffered `Channel<CastCommandEnvelope>` exposed as `commands` flow so
    commands received before the player screen binds are not lost;
  - `session: StateFlow<ReceiverSession?>` and `commands` consumed by the
    playback controller/UI.
- `TvReceiverService` is a `mediaPlayback` foreground service started from
  `MainActivity` (and kept alive while the TV receiver runs) with a
  low-importance notification: "Ready to cast" while idle and "Casting: <title>"
  while a session is active. This keeps the control server and discovery
  listeners reliable when the TV UI is backgrounded.

## Connection screen

- Shows the current device name, a freshly generated QR code (`QrCodeGenerator`
  using ZXing core) encoding the `PairingPayload` (`wvc-pair://v1?...` with
  receiver id/name/LAN host/control port/single-use pairing token/expiry),
  host:port, pairing code, and waiting state.
- Pairing codes auto-refresh when the ticket expires and on demand via
  **New code**; **Settings** opens TV settings.
- Lists persisted paired devices (loads from `TvPairingStore`).
- Uses Compose for TV Material 3 components (`MaterialTheme`, `Surface`,
  `Button`, `Text`) with D-pad focusable controls.

## Player screen and Media3/ExoPlayer

`TvPlaybackController` owns a Media3 `ExoPlayer` with `DefaultTrackSelector`
(adaptive HLS/DASH/MP4 playback), `DefaultHttpDataSource.Factory` (captured
direct-handoff headers applied per media item, cross-protocol redirects), and
`DefaultMediaSourceFactory`.

- Session start: prepares `session.request.media` at `startPositionMs`;
  applies `autoplay`; maintains the session queue.
- `PlayerView` (`useController = false`) renders video; custom TV Material
  overlay provides D-pad-focusable Play/Pause, -10s, +10s, Subtitles, and Stop
  casting buttons, plus title/queue/resolution/position metadata.
- Phone remote commands from `TvReceiverRuntime.commands`:
  - `Play` / `Pause` / `Seek` / `SetVolume` / `SetPlaybackRate`;
  - `Stop` (stops playback and ends the session);
  - `LoadMedia` (switch queue item, autoplay/start position);
  - `EnqueueMedia` / `RemoveQueueItem` (queue updates).
- Playback state is published back to the phone every 500 ms and on state
  changes (`PlaybackState` status/position/duration/buffered/volume/rate) via
  `CastControlServer.publishPlayback`.
- Buffering UI shows a progress indicator; playback status maps ExoPlayer
  `STATE_BUFFERING/READY/ENDED` to the shared `PlaybackStatus`.

### Subtitles

- `SubtitleSidecarLoader` downloads sidecar subtitle tracks supplied in
  `CastQueueItem.subtitles` (with the media item's captured headers), converts
  SRT to WebVTT via `SubtitleConverter`, caches the VTT in app cache, and adds
  `MediaItem.SubtitleConfiguration` entries (`text/vtt`, language, label,
  default selection flag).
- HLS/DASH embedded subtitle tracks are exposed automatically by ExoPlayer.
- A subtitles overlay lists all `C.TRACK_TYPE_TEXT` tracks with selection
  state and an Off action; selecting builds a `TrackSelectionOverride`.
- Subtitle styling is applied with `CaptionStyleCompat` (white text, outlined,
  translucent black background, 24sp fixed size).

### Error handling and DRM

`TvPlaybackErrorClassifier` maps ExoPlayer `PlaybackException`s to UI errors:

- `DRM`: DRM error codes or DRM causes (`DrmSessionException`,
  `UnsupportedDrmException`, `MediaDrmException`, `UnsupportedSchemeException`)
  → clear "DRM-protected and cannot be played on this device" message, exit
  button only (no retry loop);
- `AUTH`: HTTP 401/403 from `HttpDataSource.InvalidResponseCodeException`;
- `NETWORK`: network failure/timeout error codes or
  `UnknownHostException`/`ConnectException`/`NoRouteToHostException`/
  `SocketTimeoutException`;
- `GENERIC`: fallback playback failure.

Widevine is passed through by ExoPlayer using the platform DRM stack only
(no custom license proxying or key handling); streams that cannot be played
surface the DRM error clearly.

## TV settings

`TvSettingsScreen` provides:

- **Device name**: edited and saved; updates `PairingManager.receiverName`,
  regenerates pairing codes, and restarts NSD/UDP advertising with the new
  name.
- **Auto-discovery** toggle: starts/stops `NsdReceiverAdvertiser` and
  `UdpDiscoveryResponder` while the control server keeps running.
- **Allowed devices**: lists persisted `PairingManager.PairedDevice` entries
  with device name/id and a **Revoke** action that invalidates their token via
  `PairingManager.revokeDevice` (persistence updated through `TvPairingStore`).

## Protocol additions

- `CastQueueItem.subtitles: List<CastSubtitleTrack>` (url, label, language,
  mimeType, isDefault) is JSON round-tripped by `CastJson` for sidecar
  subtitle handoff.
- `PairingManager.receiverName` can be updated at runtime for device renames.

## Tests

- `TvPlaybackErrorClassifierTest` covers DRM error codes/causes, network error
  codes/causes, and generic fallback.
- Core cast tests cover protocol (including subtitles), pairing/discovery, and
  control server/client integration.
