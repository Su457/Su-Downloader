# Android Flutter UI migration

Baseline: `99fbe8c` / `backup/android-pre-flutter-20261025-99fbe8c`.

Rollback APK: `android/dist/SuDownloader-pre-flutter-99fbe8c.apk` (ignored build artifact).
SHA-256: `e21ab327f5d1676d7925b9edd62502d000e47744bd570f29ab0a83402061fb8f`.

At the October 25 baseline, the Gradle test/release build succeeded using existing incremental outputs. The user had already installed and tested the preceding version. No Android device was connected at that time.

UI reference: FlClash v0.9.2, commit `7fd417fb9a9a277c6a9339a8ac87f907df7c25f7`. Flutter SDK: 3.47.6. Android keeps ownership of downloads, persistence, cookies, proxy policy and foreground services.

## Implementation and delivery timeline

Updated 2026-12-25 against the committed code at `2b8a501`.

| Date | Commit | Implementation |
| --- | --- | --- |
| 2026-10-26 | `b3bab27` | Added Flutter module, FlClash `v0.9.2` UI components (GPL-3.0), local `dynamic_color` `2.1.0` AGP adapter, Android platform bridge, native login view, and preview activity. |
| 2026-10-26 | `7c83afe` | Removed all legacy Jetpack Compose UI sources/tests under `android/.../ui/`, switched `MainActivity` to `FlutterActivity`, added `flclash_theme` palettes/previews, `appearance_page.dart`, custom saved theme colors, continuous text scaling (`0.85`–`1.4`), and `tool/android_bridge_smoke.py`; preserved the independently installable preview baseline. |
| 2026-10-26 | `bcdfb01`, `08df97d`, `b6eefdc` | Fixed download options and link state, grouped settings and theme, history details, shared long-press menus, and interaction regressions. |
| 2026-10-26 | `d3584b8` | Recorded twelve feedback items and verification scope. |
| 2026-10-27 | `5c163d9`, `3c09271` | Hardened Douyin target-work ID validation, cache aliases and canonical URLs (`5c163d9`); fixed the initial Flutter frame and native launch-window theme continuity (`3c09271`). |
| 2026-12-17 | `dd75a69` | Restored the single-line link field, paste action and optional clipboard link suggestion. |
| 2026-12-17 to 19 | `ea8f033`, `c4ab8fa` | Muted the hidden parsing WebView where supported; desktop HTML parsing falls back to the mobile share page (8s) and yt-dlp (15s reserve) when necessary. |
| 2026-12-20 | `1ec8d1d` | Removed the separate `preview` build type, converted the existing Flutter preview identity (`com.su.downloader.preview`) into the signed Release, and unified the resolver path. |
| 2026-12-20 | `f99f6f7` | History category swiping, linked scrolling segmented control with stretchy indicator, and resilient per-category state. |
| 2026-12-20 | `be5c57c`, `ef67b5f` | Foreground idle WebView warm-up after the first displayed Flutter frame and local parsing-stage timing. |
| 2026-12-21 | `3af97c6` | Desktop Douyin web parsing stability (skipping unsigned preflight `detail` API requests for explicit videos, desktop `1280×720` / mobile `390×844` viewports and dynamic Chrome major-version UA/`UserAgentMetadata`, verify-route detection, single controlled reload and early-fail, ignoring stale `onPageFinished`) plus sanitized diagnostics and reload stats. |
| 2026-12-21 | `4be3650` | Switched `TwitterMedia` to X official GraphQL (`TweetResultByRestId`) with `api.fxtwitter.com` fallback, forwarded X cookies, cached/refreshed guest tokens, deduplicated `name=orig` parameters, and added TLS EOF/handshake timeout retries in `YdlEngine`. |
| 2026-12-21 | `5fdf40f` | Added Douyin/Xiaohongshu auth rules and per-site credential status/expiry warnings, `SiteCookieCleaner` scoped clearing, desktop UA for Douyin/Xiaohongshu, WebView pinch-zoom and `EagerGestureRecognizer` handling; removed `autoAcquireDouyinCookie` and added engine update feedback. |
| 2026-12-21 | `45f538c` | Added `ParseDiagnosis`, controlled `openOriginal` bridge command, and `_ParseFailureCard` with contextual quick actions and expandable details in the new-task sheet. |
| 2026-12-22 | `d34b59e` | Added Douyin `douyinParseMode` (`hd`/`fast` 720p) with fast mobile-share HTTP resolution, isolated cache keys, one-shot `forceDouyinHd` re-parse, and bumped Android/Flutter version to `1.6.3` / `12` (`pubspec.lock` synced). |
| 2026-12-22 | `6b3a978` | Aligned Douyin/Xiaohongshu login WebView desktop UA and `UserAgentMetadata` with local WebView Chrome major version, enabled mixed content compatibility, and injected a 1280px desktop viewport for Douyin QR login. |
| 2026-12-22 | `53d4ed2` | Extended `TwitterMedia` GraphQL/`fxtwitter` parsing to return direct metadata for single videos and single GIFs (still downloaded via `YTDLP`), avoiding an extra `yt-dlp` parse process. |
| 2026-12-22 | `e615fa6` | Switched Douyin short-link resolution to manual hop-by-hop preflight (early stop for HD/gallery, bounded HTML capture and reuse for fast mode with 4s/6s timeouts), reused cached mobile fallback during download resolve, and passed canonical URLs on one-shot HD re-parse. |
| 2026-12-22 | `ee86937` | Converted `WebViewProxyPolicy` to a lease-based controller (enabling WebView proxy only for overseas login), added domestic ByteDance CDN/SDK bypass suffixes and switched `ProxyPolicy.withUpdateProxy` to a scoped `ProxySelector` to eliminate cold-start Chromium proxy poisoning, added double-sampled early reload (`silentVerifyShell`) for Douyin desktop silent-verify shells, and upgraded `DouyinTiming`/`WebViewWarmUp` logs to `Log.i`. |
| 2026-12-23 | `6a1231c` | Separated GIF and video counts in X collections. The new-task sheet supports `GIF_ONLY` and per-file compression. Kotlin matches selected items by media identity and preserves their original numbering across retries. |
| 2026-12-23 | `165fd6f` | Switched X collection MP4 video and GIF sources to direct HTTP streaming (falling back to `yt-dlp` only for `.m3u8`), added `/tweet_video/` GIF fallback, quoted-tweet media fallback, shared `moveFile` atomic save and `.part` cleanup. |
| 2026-12-25 | `2b8a501` | Added transparent system-share `ShareActivity` (`/share`), zero-all-files-permission stage-then-publish `MediaStore`/SAF storage (`DCIM` vivo `JPG+MP4` shared-stem reservation, space stats, temp cleanup, legacy private export), `HistoryDb` v2 manifest-based safe file deletion & tightened `FileProvider`, `noBackup` AES-256-GCM encrypted `CookieStore` with backup/transfer exclusion rules and privacy toggles/sanitized diagnostics, completed-card quick media/share actions, failed-card diagnosis recovery (`reparse`), Android 15+ `DownloadService.onTimeout` protection, externalized `keystore.properties` signing, and isolated `com.su.downloader.debug`. |

## Current integration

The Flutter module lives in `flutter_ui/`; Android `MainActivity` extends
`FlutterActivity`. Kotlin `SuApp` owns downloads, configuration, history,
persistence, cookies, proxy policy, file operations (`HistoryFilePlan`,
`MediaFiles`) and foreground services. `FlutterBridge` exposes
`com.su.downloader/ui` (commands) and `com.su.downloader/ui_events` (complete
revisioned snapshots). Status changes are emitted immediately and progress-only
updates are combined within 100 ms. The main screen keeps the download, history
and settings pages mounted using `NavigationDock`. `LoginPlatformView` embeds
the native WebView and provides login status, desktop UA for Douyin and
Xiaohongshu, pinch-zoom support, and cookie save actions. `SiteCookieCleaner`
handles scoped clearing via `clearSiteCookies`, `ParseDiagnosis` powers
`_ParseFailureCard` and the controlled `openOriginal` command, and
`douyinParseMode` switches Douyin video parsing between `hd` and `fast`
(720p). `LaunchTheme` stores derived theme colors separately from `ConfigStore`.

For source structure, see [architecture](../../架构说明.md), [Android development
record](../Android开发记录.md), and the [Flutter README](../../../flutter_ui/README.md).

## Build and upgrade

From `1ec8d1d`, `android/封装.bat` invokes the signed Android Release build,
reads its output metadata and writes `android/dist/SuDownloader-Flutter-v<version>.apk`.
The current version configuration is `1.6.3` / `12` (signing credentials read
from ignored local `android/keystore.properties` or `SU_KEYSTORE_*` environment
variables, with unsigned Release fallback). Release keeps the
`com.su.downloader.preview` application ID and former preview signing key,
with the launcher label `Su Downloader`. This permits in-place upgrades of
the previously installed Flutter app. Debug uses `com.su.downloader.debug`, and
the original Compose GitHub `v1.6.0` package `com.su.downloader` and its
application data remain separate.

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
- At `e615fa6` (2026-12-22), the full offline suite passed: 140 Android Kotlin
  unit tests (`0` failures, `0` errors, `0` skipped), 44 Flutter tests,
  `flutter analyze --no-pub` with zero issues under `lib/` and `test/` (12
  pre-existing `deprecated_member_use` infos remain inside vendored
  `packages/dynamic_color/`), and 28 Douyin JS unit tests.
- At `ee86937` (2026-12-22), Android offline verification passed with 153 Kotlin
  unit tests (`0` failures), `lintDebug` with zero errors/warnings, and 28 Douyin
  JS unit tests. A local `1.6.3` signed Release APK (`com.su.downloader.preview`,
  `base.apk` SHA-256 `ad2ae2f5...`) was installed in place on a test device while
  preserving app data, and cold/warm Douyin HD parses passed with the in-app proxy
  enabled. Overseas real-site regression (X, YouTube, TikTok) and GitHub Release
  assets remain open; GitHub v1.6.0 continues to document the historic Compose
  release.
- For `6a1231c` (2026-12-23), 158 Android unit tests and 46 Flutter tests passed.
  The Flutter widget test confirms that selecting GIFs hides video quality and
  sends `GIF_ONLY` to the host. `dart analyze lib test` reported no issues.
  Local yt-dlp and FFmpeg checks used synthetic input, not a live X tweet.
- For `165fd6f` (2026-12-23), 162 Android unit tests passed (`0` failures,
  `0` errors, `0` skipped; `TwitterMediaTest` 19 tests including loopback
  `ServerSocket` HTTP checks for direct MP4, HTTP 403, invalid payloads,
  truncated stream retry cleanup, photo overwrite and `moveFile`) and
  `:app:lintDebug` passed with zero errors/warnings and zero findings in the
  modified files. `flutter_ui/` is unchanged since `6a1231c`.
- For `2b8a501` (2026-12-25), 189 Android unit tests (`0` failures, `0` errors,
  `0` skipped across 21 suites), 54 Flutter widget/unit tests, 28 Douyin JS
  tests, `flutter analyze --no-pub lib test` (0 issues), `:app:lintDebug`, and
  signed `:app:assembleRelease` (R8, resource shrinking, `:app:lintVitalRelease`,
  and APK Signature Scheme v2 verification) all passed. Real-device vivo/iQOO
  `DCIM/Su Downloader` Live Photo gallery recognition, cross-app system share,
  in-place upgrade migration and live overseas site regression remain open.
