# Site Test Suite (20+ sites)

Purpose: keep the WebView + `adblock-rust` path honest across news, social, video embed,
sports, and IPTV/catalog pages, and catch blocking regressions when bundled lists or the
engine change.

## Regression harness

`core/adblock/src/test/resources/adblock-regression/sites.json` records the expected
network decisions for 20 representative sites. Each site entry lists representative
requests with `url`, `type`, and expected `blocked` plus a `minBlockRate` floor.
`AdBlockRegressionTest` loads the four bundled filter lists (EasyList, EasyPrivacy,
uBO filters, Brave first-party), checks every request against the engine, and asserts
the per-site block-rate floor.

Run it with:

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export PATH="$JAVA_HOME/bin:$HOME/.cargo/bin:$PATH"
./gradlew :core:adblock:testDebugUnitTest --tests "*AdBlockRegressionTest"
```

The host Rust library is built automatically by the test task (`cargoBuildAdblockHost`).
Without the native library the test is skipped via `Assume`; check the task output.

## Sites covered

| Site | Category | Focus |
| --- | --- | --- |
| cnn.com | news | GPT/Prebid, first-party CDN |
| theverge.com | news | Vox CDN, Taboola, Google ads |
| bbc.com | news | Chartbeat, GPT, image CDN |
| apnews.com | news | Amazon Ads, ScorecardResearch |
| reuters.com | news | Criteo, Mixpanel |
| weather.com | embed | Yahoo ads, GTM |
| 9gag.com | embed | Taboola, DoubleClick pixels |
| genius.com | embed | Amazon Ads, Hotjar |
| twitch.tv | streaming | PubMatic, HLS segment allow-through |
| vimeo.com | streaming | Vimeo player + media CDN |
| dailymotion.com | streaming | First-party ad path allow-list |
| youtube.com | streaming | `/api/stats/ads` + `/pagead/`, manifest allow-through |
| facebook.com | social | `/tr` pixel + `/ajax/bz`, CDN allow-through |
| reddit.com | social | `/svc/shreddit/ads/`, feed allow-through |
| tiktok.com | social | `/api/ad/`, Analytics pixel |
| linkedin.com | social | `/li/ts` beacon |
| amazon.com | shopping | `/gp/ads/`, A9 pixels, image CDN |
| espn.com | sports | GPT, GTM, video manifest |
| nbcsports.com | sports | Rubicon, Branch, manifest |
| pbs.org | IPTV/catalog | GPT live-stream manifest |

## Recording regressions

1. Add or update the site entry in `sites.json` (keep `minBlockRate` equal to the
   expected blocked/total ratio rounded to three decimals).
2. Reproduce with `tools/spikes/adblock_rules/capture_requests.js` on a desktop
   Chromium session when changing expectations for real capture data.
3. Re-run `./gradlew :core:adblock:testDebugUnitTest --tests "*AdBlockRegressionTest"`.
4. For a new site or a deliberate rule change, append the date, build hash, site,
   and observed block rate to the release QA notes. A drop on an existing site is
   a regression until explained by an intentional engine/list update.

Anti-adblock coverage lives in the same test class: bait selectors (`.adsbox`,
`#google_ads_iframe`, site-specific bait), scriptlet injection (`canRunAds`),
`@@` exceptions for media manifests, `$removeparam` URL rewriting, and `$important`
precedence. First-party `.m3u8`/`.mpd`/`.m4s` playback URLs must never be blocked by
the bundled lists.

## Manual smoke additions

Run the 20 sites on a physical phone for layout/behavior checks (video starts, no
blank page, pages with bot walls skipped): CNN, The Verge, BBC News, AP News, Reuters,
Weather.com, 9GAG, Genius, Twitch, Vimeo, Dailymotion, YouTube, Facebook, Reddit,
TikTok, LinkedIn, Amazon, ESPN, NBC Sports, PBS. Record any site-specific breakage in
the release QA notes with a screenshot and the Shields decision count.
