# Battery & Network Profiling (Proxy Relay)

`LocalProxyServer` now exposes `metrics(): ProxyMetrics` with counters for
`requestsServed`, `bytesRelayed`, `activeConnections`, and `failedRequests`
(snapshot taken without blocking request handling). Use these counters to compare
direct handoff against proxy fallback and to size the foreground service.

## Method

1. Start a long stream via the phone app with the proxy forced (stream requires
   Referer/Cookie so `HandoffPlanner` selects proxy mode).
2. Capture metrics before/after a 30-minute session:
   - `ProxyMetrics.requestsServed`: manifest/segment/key request count.
   - `ProxyMetrics.bytesRelayed`: total bytes read from upstream and written to the TV.
   - `ProxyMetrics.failedRequests`: upstream/TV disconnects.
   - `ProxyMetrics.activeConnections`: should return to 0 after stop.
3. Collect device power/network counters:
   ```bash
   adb shell dumpsys batterystats --reset
   # run 30-minute session
   adb shell dumpsys batterystats > batterystats.txt
   adb shell dumpsys netstats detail > netstats.txt
   ```
   Or capture a Perfetto/Studio profiler trace for CPU/wakeups during relay.
4. Repeat the same 30-minute stream with a direct-capable URL (direct handoff) and
   compare battery percentage and mobile/Wi-Fi bytes.

## Targets and checks

- Proxy idle after stop: `activeConnections == 0`, foreground service + notification
  removed, no wakelocks held.
- Proxy relay overhead: phone-side service CPU under ~10% average on a mid-range
  device for a 1080p HLS stream; no StrictMode disk/network violations on main thread.
- Network amplification: `bytesRelayed` approximately equals upstream bytes +
  TV bytes (1x relay, no double buffering); no unbounded buffer growth.
- Direct handoff is always preferred when headers/cookies are not required; confirm
  `HandoffPlanner` picks direct mode and the battery delta is lower.
- Long sessions (>= 30 min): no ANR, no memory growth beyond Media3/browser baseline,
  notification remains dismissible/stop action works.
- Failed upstream requests surface via `failedRequests` and TV retry; no crash loop.

## Notes

- Metrics are in-memory per server instance; they reset when the foreground service
  stops. Add a debug “proxy stats” line to diagnostics if longer capture is needed.
- Screen-off playback keeps the CPU awake only through the foreground service;
  verify no additional partial wakelocks are introduced by the proxy or Cast SDK.
