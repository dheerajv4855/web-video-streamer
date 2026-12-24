# Structured Logging & Opt-in Crash Reporting

Core types live in `:core:common` (`com.zapvideostreamer.core.common.logging`):

- `StructuredLogger` keeps a bounded in-memory ring buffer (default 250 entries),
  emits to an optional sink, and formats entries as `LEVEL/tag: message key=value`.
- `LogRedaction` masks field values whose keys contain sensitive fragments:
  `authorization`, `cookie`, `token`, `password`, `secret`, `api_key`, `apikey`,
  `private_key`. Callers should still avoid logging raw URLs/query strings.
- `LogLevel` = DEBUG / INFO / WARN / ERROR.

App wiring:

- Mobile: `com.zapvideostreamer.app.diagnostics.AppDiagnostics` installs the default
  uncaught-exception handler, forwards entries to logcat (`WVC/<tag>`), and mirrors
  WARN/ERROR entries to `files/diagnostics/crashes/events.log` only when the user
  opts in. Crash stack traces go to `files/diagnostics/crashes/crash-<ts>.log`
  (local only). Toggle and clear are in Settings → Diagnostics & crash reports.
- TV: `com.zapvideostreamer.tv.receiver.TvDiagnostics` provides the same opt-in local
  crash storage and logcat sink (`WVC-TV/<tag>`); toggle and clear are in TV Settings.
- Both default to **off** and never upload anything.

Usage:

```kotlin
AppDiagnostics.get(context).log(
    LogLevel.INFO,
    "Casting",
    "session_started",
    mapOf("streamType" to stream.type.name),
)
```

Keep tags short and event names stable (snake_case) so log-based regression checks
remain greppable.
