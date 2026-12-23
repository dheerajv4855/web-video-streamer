# Media Sniffing & Playlist Parsing

Phase 4 implements media detection and manifest parsing across
`:core:playlist` (pure Kotlin/JVM) and `:core:sniff` (Android library), wired
into the browser shell in `:app-mobile`.

## Models (`:core:playlist`)

`MediaModels.kt` defines:

- `MediaStreamType` (HLS, DASH, PROGRESSIVE, AUDIO, SUBTITLE, UNKNOWN) and
  `MediaOrigin` (network, video element, fetch, XHR, MediaSource, player,
  subtitle track).
- `MediaStream`: URL, page URL, type, origin, title, MIME type, poster,
  duration, captured `headers`, `cookies`, `userAgent`, `referer`, detected
  timestamp, `EncryptionInfo`, parsed `HlsPlaylistInfo` / `DashManifestInfo`,
  recovered `blobUrl`, and `player` name.
- HLS types: `HlsPlaylistInfo`, `HlsVariant`, `MediaRendition`, `HlsSegment`,
  `HlsKey`, `PlaylistKind`, `EncryptionInfo`.
- DASH types: `DashManifestInfo`, `DashRepresentation`.

## HLS / M3U8 parser

`M3u8Parser` parses:

- master vs media playlists (`PlaylistKind`), VOD/live/ended state, target
  duration, media sequence, independent segments;
- `#EXT-X-STREAM-INF` variants with bandwidth, average bandwidth, resolution,
  frame rate, codecs, audio/subtitle groups;
- `#EXT-X-MEDIA` audio/subtitle renditions with language, default/autoselect,
  channels, forced;
- media segments with duration, sequence, title, byte range, and per-segment
  active key;
- `#EXT-X-KEY` / `#EXT-X-SESSION-KEY` (`METHOD`, `URI`, `IV`, `KEYFORMAT`,
  `KEYFORMATVERSIONS`) and relative URI resolution;
- encryption classification via `EncryptionInfo.fromHlsKeys`:
  - `AES-128` → encrypted, not DRM;
  - `SAMPLE-AES` / `SAMPLE-AES-CTR` or non-`identity` key formats (e.g.
    FairPlay `com.apple.streamingkeydelivery`) → encrypted + DRM flagged.

## DASH parser

`DashManifestParser` parses static/dynamic MPDs, ISO-8601 durations,
`Period` → `AdaptationSet` → `Representation` with mime/codecs/bandwidth/
resolution/language/BaseURL, `SegmentTemplate` fields (media, initialization,
startNumber, duration, timescale), and `ContentProtection` scheme IDs (DRM /
encrypted flag). XML parsing disables DTD/external entities.

## Subtitle conversion

`SubtitleConverter` handles WebVTT and SRT:

- format detection from URL/MIME (`detectFormat`);
- SRT → WebVTT and WebVTT → SRT conversion (BOM/CRLF handling, cue IDs and
  VTT cue settings stripping, multi-line cues, blank-line separation);
- WebVTT normalization.

`MediaSniffer.extractSubtitleAsWebVtt(streamId)` fetches a detected subtitle
track using captured headers/cookies/UA/Referer and converts it to WebVTT.

## Media sniffer (`:core:sniff`)

### Request classification

`MediaRequestClassifier` classifies media by:

1. segment extensions (`.ts`, `.m4s`, `.m4f`) → ignored as segments;
2. content type/`Accept` (`mpegurl`, `dash+xml`, `video/*`, `audio/*`,
   `text/vtt`, `subrip`, `video/iso.segment`);
3. extension (`.m3u8`, `.m3u`, `.mpd`, `.mp4`, `.m4v`, `.webm`, `.mkv`, `.mov`,
   `.flv`, `.3gp`, `.ogv`, `.avi`, `.mp3`, `.m4a`, `.aac`, `.ogg`, `.oga`,
   `.wav`, `.flac`, `.opus`, `.wma`, `.vtt`, `.srt`).

Non-media URLs and segments are ignored. `MediaSniffer` applies an optional
`requestFilter`; the app passes a filter backed by
`AdBlockController.isUrlBlockedSilently`, so ad/tracker media requests are
excluded without double-counting shields stats.

### Captured request context

For every detected stream, `MediaSniffer` captures request headers plus
cookies (`CookieManager` in the app), user agent (request header or current
WebView UA), and Referer (header or page URL).

### JS probe and bridge

`MediaProbeScriptBuilder` builds the injected probe script (`wvcSniff`
JavaScript bridge, implemented by `MediaSnifferJsBridge`):

- enumerates `<video>`/`<audio>` (`src`, `currentSrc`, `<source>`, poster,
  duration, `document.title`) and `<track>` elements (label/language/kind);
- wraps `window.fetch` and `XMLHttpRequest` to report media URL/method/
  request headers and response `Content-Type` (including relative URL
  resolution and response URL);
- wraps `URL.createObjectURL` and `MediaSource.prototype.addSourceBuffer` to
  map blob URLs to MediaSource and capture codecs/MIME;
- watches globals `Hls` (`loadSource`), `dashjs` (`MediaPlayer` initialize /
  attachSource), and `shaka.Player.load` to capture player manifest URLs;
- rescans on DOMContentLoaded/load, loadedmetadata/durationchange/play,
  timed rescans, and a debounced MutationObserver for SPA changes;
- reports JSON payloads through `MediaSnifferJsBridge.report` (payload size
  capped).

`MediaSniffer` merges/deduplicates network and JS candidates by URL, keeps
the richest metadata, and recovers manifests for blob/MSE playback:

- player reports with manifest URLs create/enrich manifest streams;
- pending blob candidates (video element + MediaSource MIME/poster/duration)
  are attached to the latest manifest stream for that page, or merged when
  the manifest appears later;
- if no manifest is recovered, nothing playable is exposed for blob-only
  candidates.

### Manifest inspection

`MediaSniffer.inspectManifest` fetches a manifest with a
`ManifestFetcher` (`HttpUrlConnectionManifestFetcher` in the app) using the
captured headers/cookies/UA/Referer and parses HLS or DASH content, updating
type, variants/representations, duration, and encryption/DRM state. The
ViewModel launches inspection on background `viewModelScope` when a manifest
stream is detected, and `MediaScreen` Refresh re-runs inspection.

## Browser shell integration

- `BrowserWebViewClient.shouldInterceptRequest` lets `AdBlockWebViewClient`
  decide blocking first; allowed media-looking requests are forwarded to
  `BrowserViewModel.onMediaNetworkRequest`. Segments/non-media are ignored.
- The WebView registers the `wvcSniff` bridge; the probe script is evaluated
  on `onPageStarted` (and as a fallback on `onPageFinished`). Bridge reports
  call `BrowserViewModel.onMediaJsReport`.
- Browser menu → **Detected media** opens `MediaScreen` (title, type, source/
  origin + player, URL, encryption/DRM badge, HLS/DASH summary, Open/Remove,
  Refresh/Clear).
- Ad/tracker filtering uses the adblock engine silently; segment requests are
  filtered by the classifier.

## Tests

- `:core:playlist`: `M3u8ParserTest`, `DashManifestParserTest`,
  `SubtitleConverterTest` (17 tests).
- `:core:sniff`: `MediaRequestClassifierTest`, `MediaSnifferTest` (network
  context capture, filtering, dedupe/merge, video/track/fetch/XHR/MediaSource/
  player reports, blob manifest recovery, manifest inspection, HLS/DASH DRM
  flags, subtitle extraction), `MediaProbeScriptBuilderTest`.
- `:core:adblock`: silent adblock filter check test.
