# Android Flutter UI migration

Baseline: `97f2c3e` / `backup/android-pre-flutter-20261025-97f2c3e`.

Rollback APK: `android/dist/SuDownloader-pre-flutter-97f2c3e.apk` (ignored build artifact).
SHA-256: `e21ab327f5d1676d7925b9edd62502d000e47744bd570f29ab0a83402061fb8f`.

At the October 25 baseline, the Gradle test/release build succeeded using existing incremental outputs. The user had already installed and tested the preceding version. No Android device was connected at that time.

UI reference: FlClash v0.9.2, commit `7fd417fb9a9a277c6a9339a8ac87f907df7c25f7`. Flutter SDK: 3.47.6. Android keeps ownership of downloads, persistence, cookies, proxy policy and foreground services.

## Implementation and delivery timeline

Updated 2026-12-21 against the committed code at `844e481`.

| Date | Commit | Implementation |
| --- | --- | --- |
| 2026-10-26 | `822cf46` | Added Flutter module, FlClash `v0.9.2` UI components (GPL-3.0), local `dynamic_color` `2.1.0` AGP adapter, Android platform bridge, native login view, and preview activity. |
| 2026-10-26 | `ce74bdc` | Removed all legacy Jetpack Compose UI sources/tests under `android/.../ui/`, switched `MainActivity` to `FlutterActivity`, added `flclash_theme` palettes/previews, `appearance_page.dart`, custom saved theme colors, continuous text scaling (`0.85`–`1.4`), and `tool/android_bridge_smoke.py`; preserved the independently installable preview baseline. |
| 2026-10-26 | `d97c250`, `e92cde3`, `8ab625b` | Fixed download options and link state, grouped settings and theme, history details, shared long-press menus, and interaction regressions. |
| 2026-10-26 | `48d5e93` | Recorded twelve feedback items and verification scope. |
| 2026-10-27 | `7f0c309`, `8522afd` | Hardened Douyin target-work ID validation, cache aliases and canonical URLs (`7f0c309`); fixed the initial Flutter frame and native launch-window theme continuity (`8522afd`). |
| 2026-12-17 | `627e337` | Restored the single-line link field, paste action and optional clipboard link suggestion. |
| 2026-12-17 to 19 | `17b3439`, `17276b4` | Muted the hidden parsing WebView where supported; desktop HTML parsing falls back to the mobile share page (8s) and yt-dlp (15s reserve) when necessary. |
| 2026-12-20 | `8442813` | Removed the separate `preview` build type, converted the existing Flutter preview identity (`com.su.downloader.preview`) into the signed Release, and unified the resolver path. |
| 2026-12-20 | `c6f574f` | History category swiping, linked scrolling segmented control with stretchy indicator, and resilient per-category state. |
| 2026-12-20 | `052a970`, `82956a9` | Foreground idle WebView warm-up after the first displayed Flutter frame and local parsing-stage timing. |
| 2026-12-21 | `844e481` | Desktop Douyin web parsing stability (skipping unsigned preflight `detail` API requests for explicit videos, desktop `1280×720` / mobile `390×844` viewports and dynamic Chrome major-version UA/`UserAgentMetadata`, verify-route detection, single controlled reload and early-fail, ignoring stale `onPageFinished`) plus sanitized diagnostics and reload stats. |

## Current integration

The Flutter module lives in `flutter_ui/`; Android `MainActivity` extends
`FlutterActivity`. Kotlin `SuApp` owns downloads, configuration, history,
persistence, cookies, proxy policy, file operations (`HistoryFilePlan`,
`MediaFiles`) and foreground services. `FlutterBridge` exposes
`com.su.downloader/ui` (commands) and `com.su.downloader/ui_events` (complete
revisioned snapshots). Status changes are emitted immediately and progress-only
updates are combined within 100 ms. The main screen keeps the download, history
and settings pages mounted using `NavigationDock`. `LoginPlatformView` embeds
the native WebView and provides login status and cookie actions. `LaunchTheme`
stores derived theme colors separately from `ConfigStore`.

For source structure, see [architecture](../架构说明.md), [Android development
record](../Android开发记录.md), and the [Flutter README](../../flutter_ui/README.md).

## Build and upgrade

From `8442813`, `android/封装.bat` invokes the signed Android Release build,
reads its output metadata and writes `android/dist/SuDownloader-Flutter-v<version>.apk`.
The current version configuration is `1.6.0` / `9`. Release keeps the
`com.su.downloader.preview` application ID and former preview signing key,
with the launcher label `Su Downloader`. This permits in-place upgrades of
the previously installed Flutter app. The original Compose GitHub `v1.6.0`
package `com.su.downloader` and its application data remain separate.

The rollback baseline and October preview checks above are historical
records. The tagged preview build instructions in the two linked October
reports refer to the build variants available at those commits.

## Verified checks and open device coverage

- [October 26 feedback fixes](android-flutter-feedback-20261026.md) record
  Flutter 23 tests, Android 78 tests, preview and debug builds, and a partial
  isolated-emulator download/history exercise. The emulator host failure
  limited the complete history-delete matrix.
- [October 27 startup theme fix](android-startup-theme-20261027.md) records
  Flutter 31 tests, Kotlin 91 tests, preview build/vital lint and three
  rendered startup themes.
- The December commits add tests for clipboard behavior, history paging,
  resolver fallback, timing, reload handling and sanitized diagnostics. Four
  local Kotlin test XML reports dated December 21 (`17:52:56`, Asia/Shanghai)
  contain 68 passing tests (`DouyinGalleryTest` 7, `DouyinParseTimingTest` 6,
  `DouyinWebResolverTest` 33, `YdlEngineRequestTest` 22; 0 failures, 0 errors,
  0 skipped). On December 21 two existing Flutter APKs (the December 20 `dist`
  artifact and the December 21 Gradle release output) were statically verified
  for package identity, version, ABI and v2 signing. The recorded hashes,
  sizes and report details are in the [Android development record](../Android开发记录.md).
- Exact commit identity of the local artifacts and reports, full December
  test run and actual device upgrade/real-site matrix remain unconfirmed.
  GitHub v1.6.0 continues to document the historic Compose release.
