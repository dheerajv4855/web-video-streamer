# ADR 0003: Android SDK levels and Kotlin/Compose stack

- Status: Accepted
- Date: 2026-12-22
- Phase: 0 (Decisions & Spikes)

## Context

The monorepo needs one toolchain baseline across `:app-mobile`, `:app-tv`, and
core libraries, covering WebView, Media3, Cast SDK, and Compose for TV while
keeping the latest runtime behavior.

## Decision

- **minSdk 26** (Android 8.0). Covers adaptive icons, modern WebView, Media3,
  and avoids legacy support shims; Phase 0 suggested 26.
- **compileSdk 37** with **compileSdkMinor 2** (API 37.2 platform), **targetSdk
  37** (latest at decision time). Current AndroidX/Compose artifacts require
  compileSdk 37.1+.
- **Kotlin 2.5.x** (via AGP 9.5 built-in Kotlin and KGP alignment), **AGP
  9.5.3**, **Gradle 9.6**, JDK 17 bytecode target.
- UI: **Jetpack Compose** with Compose BOM 2026.12.00 + Material 3 on mobile;
  **Compose for TV** (`androidx.tv:tv-material` 1.1.0) on TV.
- Playback: **Media3/ExoPlayer 1.11.2** (HLS, DASH, UI, session).
- Async: **Coroutines/Flow 1.11.0**; tests use JUnit4, Truth, Turbine, and
  `kotlinx-coroutines-test`; Rust engine tests use Cargo.
- Quality: ktlint + detekt 2.0 (maxIssues 0), Android Lint, version catalog in
  `gradle/libs.versions.toml`.
- Native: Rust stable (edition 2024 requires ≥1.85; CI uses stable) + Android
  NDK 28.2.13676358 for the `adblock-rust` JNI crate.
- Module boundaries and data flow are documented in `docs/architecture.md`;
  dependencies point inward to `:core:common`, with `:core:common` and
  `:core:playlist` as pure Kotlin/JVM modules.

## Consequences

- Mobile and TV share the same Kotlin/Compose/Media3 baseline; TV uses TV
  Material for D-pad focus behavior.
- AGP/Gradle/Kotlin must move together; CI installs the NDK and Rust targets
  for native adblock builds and host tests.
- Google Play target-SDK policy will require bumping `targetSdk` over time;
  compileSdk/targetSdk are isolated in the version catalog.
