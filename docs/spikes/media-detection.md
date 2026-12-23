# Spike: Media detection coverage (`shouldInterceptRequest` vs JS hooks)

Date: 2026-12-22

## Method

Built a small fixture page (`tools/spikes/media/media-probe.html`) that loads:

- `<video poster="/static/poster.jpg">` with an `<source src="/media/source.webm">`
- `<audio src="/media/source.mp3">`
- `fetch('/hls/master.m3u8', { headers: { 'X-Probe': 'hls' } })`
- `fetch('/hls/segment-1.m4s')`
- `fetch('/video/movie.mp4')`
- `XMLHttpRequest` to `/dash/manifest.mpd`
- a `MediaSource` + `URL.createObjectURL` assigned to `<video>.src` and
  `addSourceBuffer('video/mp4; codecs="avc1.42E01E"')`

`tools/spikes/media/run_media_spike.js` serves the fixture on localhost, runs
it in headless Chrome, captures network-level requests (the analogue of
`shouldInterceptRequest`) and injects JS hooks (fetch/XHR/MediaSource/
createObjectURL/DOM probe). Output is saved in
`docs/spikes/data/media-probe-result.json`.

## Observed coverage

Network-level capture saw:

- `fixture.html` (document), `app.css` (stylesheet), `poster.jpg` (image)
- `master.m3u8`, `segment-1.m4s`, `movie.mp4` (fetch)
- `manifest.mpd` (xhr)
- `source.webm`, `source.mp3` (video/audio elements)

JS hooks additionally saw:

- fetch URL, method, and request headers (`X-Probe: hls`)
- XHR URL and method (`/dash/manifest.mpd`)
- `MediaSource.addSourceBuffer` MIME/codecs (`video/mp4; codecs="avc1.42E01E"`)
- `URL.createObjectURL` mapping (blob URL → isMediaSource=true)
- `<video>`/`<audio>` `src`, `currentSrc`, `poster`, and `<source>` children

Network-level capture did **not** see the `blob:` URL as a network request,
had no codec/MIME/MediaSource context, and no DOM title/poster/duration.

## Coverage matrix

| Source / mechanism | `shouldInterceptRequest` | JS hooks / DOM probe | Notes |
| --- | --- | --- | --- |
| Direct MP4/WebM/MP3/`<video src>` | Yes (URL + type/extension) | Yes (DOM + response metadata) | Use both; network layer sees headers/cookies |
| HLS master/media playlist (`.m3u8`) | Yes (URL/content type heuristics) | Yes (fetch/XHR hook captures URL + headers) | Native player/HLS.js manifests travel over HTTP |
| DASH manifest (`.mpd`) | Yes | Yes (fetch/XHR hook) | Same as HLS |
| Segments (`.m4s`, `.ts`, audio) | Yes | Usually yes via fetch/XHR hooks | Filter noise; don't surface segments as streams |
| `blob:` MediaSource URL | No — blob URLs never hit network interception | Yes (`createObjectURL`, `addSourceBuffer`, `<video>.src`) | Must map blob to manifest/player session; expose MIME/DRM signal |
| `hls.js` / `dash.js` / Shaka | Manifest URL visible at network layer | Hooks see manifest fetch/XHR + headers; player globals (`Hls`, `dashjs`, `shaka`) can identify instance | Network layer alone cannot tell player/stream grouping; hooks improve titles/grouping |
| DRM / EME | Partially (license URL patterns) | Yes (`navigator.requestMediaKeySystemAccess`, `MediaKeys`, `encrypted` events) | Flag as DRM/unsupported; do not attempt bypass |
| Request headers/cookies/Referer/UA | Request headers visible in `WebResourceRequest`; cookies via CookieManager | JS fetch/XHR hooks see custom headers but not HttpOnly cookies | Capture from WebView request + CookieManager; merge at handoff |
| Response body / manifest internals | Not available in `WebResourceRequest` | Possible via custom fetch/XHR wrapper, but fragile | Prefer URL-based proxy fetch from phone/TV later; don't parse inside page |

## Recommendation

Use a hybrid detector in Phase 4:

1. **Network layer** (`shouldInterceptRequest`): classify URLs by extension,
   request type and host; capture headers/Referer/UA/cookies; de-duplicate and
   filter ad/tracker requests.
2. **JS layer** (injected probe): enumerate `<video>`/`<audio>`/`<source>`,
   hook `fetch`/`XHR`/`MediaSource.addSourceBuffer`/`URL.createObjectURL`, and
   inspect player globals (`hls.js`/`dash.js`/Shaka) for manifest URLs, titles,
   posters, duration, and blob-to-MSE links.
3. **Reporter bridge**: merge candidates by URL/normalized manifest identity,
   flag encrypted/DRM streams early, and prefer manifest URLs over segments.
4. Keep a fixture/harness equivalent to `tools/spikes/media` as a regression
   test for detection coverage on WebView (including blob/MSE and player
   variants).
