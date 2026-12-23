# Phase 0 spikes

Reproduction instructions for the Phase 0 evidence. Node/Playwright and Core
Rust builds are optional and are not part of the Android build.

## 1. WebView + adblock-rust block rate

```sh
# 1. Temporary Node/Playwright setup (playwright-core only; no repo dependency)
TMP=$(mktemp -d)
cd "$TMP" && npm init -y && npm install playwright-core@1.66.1
# CHROME_PATH must point to a Chromium/Chrome binary; default matches the
# Playwright cache layout on macOS. Override for other machines.
export CHROME_PATH="$HOME/Library/Caches/ms-playwright/chromium-1200/chrome-mac-arm64/Google Chrome for Testing.app/Contents/MacOS/Google Chrome for Testing"
export NODE_PATH="$TMP/node_modules"
cd /path/to/web-video-caster-free

# 2. Capture requests from 10 sites (edit sites.json to change the set)
node tools/spikes/adblock_rules/capture_requests.js /tmp/adblock-spike-requests.json

# 3. Fetch full default filter lists
mkdir -p /tmp/wvc_lists
curl -sL -o /tmp/wvc_lists/easylist.txt https://easylist.to/easylist/easylist.txt
curl -sL -o /tmp/wvc_lists/easyprivacy.txt https://easylist.to/easylist/easyprivacy.txt
curl -sL -o /tmp/wvc_lists/ubo-filters.txt https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/filters.txt
curl -sL -o /tmp/wvc_lists/brave-firstparty.txt https://raw.githubusercontent.com/brave/adblock-lists/master/brave-lists/brave-firstparty.txt

# 4. Evaluate requests through adblock-rust (same crate as production)
cargo run --release --manifest-path core/adblock/rust/Cargo.toml \
  --example adblock_spike -- /tmp/adblock-spike-requests.json \
  /tmp/wvc_lists/easylist.txt /tmp/wvc_lists/easyprivacy.txt \
  /tmp/wvc_lists/ubo-filters.txt /tmp/wvc_lists/brave-firstparty.txt \
  > docs/spikes/data/adblock-rust-results.json
```

Results and analysis: `docs/spikes/adblock-rust-webview.md`.

## 2. Media detection probe

Requires the same temporary `playwright-core` and `CHROME_PATH` as above.

```sh
export NODE_PATH="$TMP/node_modules"
node tools/spikes/media/run_media_spike.js > docs/spikes/data/media-probe-result.json
```

Results and coverage matrix: `docs/spikes/media-detection.md`.

## 3. GeckoView + uBO and platform stack

Desk research and decision records:

- `docs/spikes/geckoview-ubo.md`
- `docs/adr/0001-browser-engine.md`
- `docs/adr/0002-cast-transport-and-scope.md`
- `docs/adr/0003-platform-stack.md`
