# Spike: WebView + `adblock-rust` block rate on 10 real sites

Date: 2026-12-22
Engine: `adblock` 0.14.0 (same crate/version used by `:core:adblock`)
Filter lists (full upstream snapshots fetched on 2026-12-22):

- EasyList (`easylist.to`) — 2.1 MB
- EasyPrivacy (`easylist.to`) — 1.5 MB
- uBlock Origin filters (`uAssets/master/filters/filters.txt`) — 444 KB
- Brave first-party (`brave-lists/brave-firstparty.txt`) — 216 KB

## Method

1. Headless Chrome for Testing (Chromium 1200 via Playwright Core 1.66.1, macOS arm64,
   desktop UA, 1280×800) visited 10 accessible public sites.
2. Each page waited for `domcontentloaded` plus 7 seconds; every unique HTTP(S)
   request was recorded as `(method, resourceType, URL)` with the site page as
   `sourceUrl` (`tools/spikes/adblock_rules/capture_requests.js`).
3. The captured request log was evaluated with `adblock-rust` through
   `core/adblock/rust/examples/adblock_spike.rs` (same `FilterSet`/`Engine`
   path as production, full lists joined with newlines).
4. Sites returning bot walls (Forbes/NYT/IMDb: HTTP 403/202 with <15 requests)
   were replaced with accessible alternatives (AP News/Weather.com/Genius).

Method limits: headless traffic differs from a real phone session; ads that
are first-party/SSAI, loaded only after interaction, or bundled into media
segments are not counted as blocked; cosmetic/scriptlet runtime was not
measured pixel-by-pixel here. The result is a network-blocking coverage signal,
not a full UX ad-block score.

## Results

Overall: **3,533 of 5,140 requests blocked (68.7%)**.

| Site | Category | Requests | Blocked | Block rate | Cosmetic selectors for URL |
| --- | --- | ---: | ---: | ---: | ---: |
| cnn.com | news | 475 | 370 | 77.9% | 490 |
| theverge.com | news | 345 | 167 | 48.4% | 481 |
| bbc.com/news | news | 163 | 68 | 41.7% | 486 |
| apnews.com | news | 1317 | 1087 | 82.5% | 487 |
| twitch.tv | streaming | 861 | 498 | 57.8% | 5 |
| vimeo.com/76979871 | streaming | 284 | 47 | 16.5% | 477 |
| dailymotion.com | streaming | 140 | 3 | 2.1% | 483 |
| 9gag.com | embed | 582 | 510 | 87.6% | 484 |
| weather.com | embed | 607 | 476 | 78.4% | 485 |
| genius.com | embed | 366 | 307 | 83.9% | 481 |

By category:

| Category | Requests | Blocked | Block rate |
| --- | ---: | ---: | ---: |
| embed | 1555 | 1293 | 83.2% |
| news | 2300 | 1692 | 73.6% |
| streaming | 1285 | 548 | 42.6% |

Blocked requests by `adblock-rust` request type: `image` 1926, `document` 688,
`xmlhttprequest` 469, `script` 407, `other` 36, `stylesheet` 5, `media` 2.

Representative blocked hosts: `cm.g.doubleclick.net`, `pagead2.googlesyndication.com`,
`simage2.pubmatic.com`, `s.amazon-adsystem.com`, `live.primis.tech`,
`match.adsrvr.org`, `id5-sync.com`, `pbsj.bricks-co.com`, `s.seedtag.com`.

Raw summary: `docs/spikes/data/adblock-rust-results.json`.

## Interpretation

- News and embed-heavy sites show strong network-block rates (74–83%), which
  validates `adblock-rust` as the engine for the WebView layer.
- Streaming home/watch pages score lower because much of their traffic is the
  player, CDN, DRM license traffic, and first-party/SSAI ad stitching; those
  cannot be reliably removed by generic URL/cosmetic filters. Product copy
  must not promise YouTube/in-stream ad removal.
- Cosmetic rules are present in volume for most tested URLs, but real
  invisibility depends on WebView injection and SPA mutation handling; that
  belongs in device regression tests (Phase 9).
- The WebView path has no engine/API limitation that blocks the MVP; the
  remaining work is hardening and site regression coverage.

## Reproduction

See `tools/spikes/README.md`.
