# Su Downloader Android Flutter UI

This module supplies the Android interface. Kotlin owns downloads, persistence, credentials, file operations and foreground services. See the [architecture](../docs/架构说明.md) for the bridge contract and the [migration decision](../docs/decisions/android-flutter-migration.md) for upgrade compatibility.

## SDK and setup

[.flutter-version](.flutter-version) pins Flutter **3.47.6**, which bundles Dart **3.13.5**. [pubspec.yaml](pubspec.yaml) declares the compatible Dart range and local packages. The Android build prefers `android/tools/flutter` and falls back to `flutter` on `PATH`. On a fresh checkout, run these commands in PowerShell from the repository root after preparing the [Android toolchain](../android/README.md).

```powershell
$tag = (Get-Content -Raw .\flutter_ui\.flutter-version).Trim()
git -c core.longpaths=true clone --branch $tag --depth 1 https://github.com/flutter/flutter.git android/tools/flutter
.\android\build.bat assembleDebug
```

The [build script](../android/build.bat) loads the portable environment, runs `flutter pub get` in this module and then invokes Gradle. The [host settings](../android/settings.gradle.kts) include the generated `.android/include_flutter.groovy`. If that file is missing, check the SDK path and dependency resolution first. Keep [pubspec.lock](pubspec.lock) under version control. Local SDKs, caches, generated host files and APKs stay out of Git.

## UI and native bridge

[main.dart](lib/main.dart) defers the first frame while loading native settings and dynamic colors. Timeouts and a retry screen handle initialization failures. The UI sends derived window colors back to Android via `syncLaunchTheme`. The three main pages stay mounted when switching tabs. Recreating the activity reconnects the UI to the application-owned queue. Both `MainActivity` and `ShareActivity` share `SuApp.flutterEngineGroup` to reuse Dart VM caches; when launched via `ShareActivity` at initial route `/share`, `SuDownloaderApp` mounts only [share_page.dart](lib/pages/share_page.dart) over a transparent window (and `shareMode = quick` with a single link enqueues natively without even creating a Flutter engine).

[NativeApi](lib/native_api.dart) and [FlutterBridge](../android/app/src/main/java/com/su/downloader/platform/FlutterBridge.kt) share two channels. The revision counter belongs to the native bridge instance.

| Channel | Contract |
| --- | --- |
| MethodChannel `com.su.downloader/ui` | Request a snapshot, parse a link, start/cancel/dismiss batch parsing, enqueue or control a task, query history, update settings, manage site credentials, request/check notifications, check/download/install app updates, export/import sanitized backups, inspect sibling edition installs or open manufacturer keep-alive settings. |
| EventChannel `com.su.downloader/ui_events` | Send complete snapshots with `revision`, `settings`, `tasks`, `parse`, `batch`, `appUpdate`, `network` and `historyRevision`. State transitions publish immediately. Progress-only updates are combined over a 100 ms window. |

On startup or reconnection, Dart subscribes to events and requests a snapshot. It ignores older revisions so a late reply cannot overwrite newer state. The [history page](lib/pages/history_page.dart) watches `historyRevision` and fetches matching records separately.

- **Parsing, duplicates, gallery picking & batching.** The [new-task sheet](lib/pages/new_task_sheet.dart) passes the current parse generation with `enqueue` (including optional per-item `selectedIndices` from the 3-column thumbnail grid for Douyin, Xiaohongshu and X collections). Dart clears draft options when the generation changes. [DownloadActions](../android/app/src/main/java/com/su/downloader/platform/DownloadActions.kt) rejects stale or duplicate submissions and attaches non-blocking duplicate / quality-upgrade summaries (`DuplicateChecker`). Multi-link paste (up to 20 deduplicated links) dispatches to `BatchParseCoordinator` for serialized parsing with per-link failure isolation.
- **X collections.** For `TWITTER_MEDIA`, [media options](lib/media_options.dart) count GIFs separately from photos and videos. `GIF_ONLY` selects animated GIFs and `MOTION_ONLY` selects ordinary videos. The GIF size target applies to each file. Other gallery backends can already include GIFs in `imageCount`; do not add `gifCount` to their totals.
- **Task and file actions.** Queue actions use `taskId` (`pause`, `resume`, `cancel`, `retry`, `retryFailedItems`, `reparse`, `remove`, `open`, `share`, `saveToGallery`, `folder`). Completed cards display direct media buttons (`播放`/`查看`, `分享`, `打开目录`/`存入相册`) and move `retry`/`remove` into a visible `更多操作` menu while keeping long-press menus; partial or failed collections expose `仅重试失败项`; failed cards render contextual diagnosis actions (`重新登录`, `重新解析`, `检查引擎更新`, `检查代理`, `存储设置`). History actions use the numeric record ID. For deletion, `withFiles` sends the previewed `confirmedFiles` list to native manifest/whitelist deletion (`HistoryFilePlan`), preserving unrelated user files. Clearing finished history preserves the media.
- **Login.** The [login page](lib/pages/login_page.dart) embeds an Android WebView. A per-view channel, `com.su.downloader/login/<id>`, handles status, save, reload and back. The UI receives credential summaries. Keep raw cookies out of Dart, test output and logs. Use `clearSiteCookies` for one site and reserve `clearCookies` for a confirmed global clear.

## Packaging and upgrades

With the original signing materials available locally, run `.\android\封装.bat` from the repository root. The [packaging script](../android/封装.bat) reads the release version from Gradle output metadata and copies the signed APK to `android/dist/SuDownloader-Flutter-v<versionName>.apk`.

The launcher displays `Su Downloader`. Release 2.0.0 uses `com.su.downloader`, the same application ID as Compose 1.6.0. The earlier Flutter preview (`com.su.downloader.preview`) and debug builds (`com.su.downloader.debug`) have separate storage. Keep the preview installed until you have verified the [backup and migration](../docs/decisions/android-flutter-migration.md).

## Checks

From the repository root, after dependency resolution, use the checks relevant to the change.

```powershell
Push-Location .\flutter_ui
try {
    ..\android\tools\flutter\bin\flutter.bat analyze --no-pub lib test
    ..\android\tools\flutter\bin\flutter.bat test --no-pub
} finally {
    Pop-Location
}
```

For native command or snapshot changes, run `.\android\build.bat testDebugUnitTest assembleDebug` from the repository root. The [bridge contract tests](../android/app/src/test/java/com/su/downloader/platform/UiBridgeContractTest.kt) cover credential summaries, allowed task actions, snapshot fields and subtitle matching. See the [Android checks](../android/README.md) for other native changes.

**Use an isolated emulator with a Debug APK and disposable data only** for [android_bridge_smoke.py](tool/android_bridge_smoke.py). It changes settings, restarts the app, downloads media and exercises both record-only and record-plus-file deletion. It depends on the `ext.su.bridge` VM extension registered under `kDebugMode`. Release builds omit this extension.

The script expects a local HTTP server serving a short `sample.mp4` at a URL reachable from the emulator. The default `http://127.0.0.1:8765/sample.mp4` refers to the emulator's loopback address. If serving from the host, arrange port forwarding with `adb reverse` or pass an emulator-reachable URL via `--url`. Use `--serial` to select the isolated emulator.

## Vendored components

Su Downloader’s own Flutter code and documentation are licensed under [GPL-3.0-only](LICENSE). Keep upstream attribution, licenses and local changes with each third-party package.

- [FlClash v0.9.2](packages/flclash_ui/UPSTREAM.md) (GPL-3.0) supplies the common widgets, helpers and shader. The local adaptations cover asset paths, menu placement and the history selection indicator. The full upstream client and its development rules are outside this module.
- [dynamic_color 2.1.0](packages/dynamic_color/UPSTREAM.md) (Apache-2.0) keeps the original Dart and Android sources. Its Android Gradle adapter uses the host's compile SDK and Kotlin plugin setup.

## UI and development history

> Android and Flutter implementation through `c714ba0` (2026-12-27).

The three destinations (downloads, history, settings) stay mounted under
`NavigationDock` with configurable fade/slide transition animations, while
`/share` serves the standalone transparent system-share bottom sheet
(`SharePage`) sharing `SuApp.flutterEngineGroup` and supporting three share
modes (`sheet`, `preview`, `quick`) plus multi-link batch sharing (up to 20
links). New installs open the normal Downloads tab with a dismissible welcome card,
storage shortcut and optional migration prompt. The first queue admission enables
contextual notification and completion tips. Permission requests require a tap.
Upgrades and `/share` skip the welcome card. Searchable help articles link to settings.
Full Chinese/English localization (`lib/l10n.dart`,
`ui_localizations.dart`) supports live system-locale tracking plus explicit
`zh`/`en` switching (`appLanguage`) while preserving canonical group keys and
Chinese defaults in existing widget tests. New-task and share previews add
non-blocking duplicate / quality-upgrade banners, 3-column per-item gallery
selection grids, partial-failure `仅重试失败项` recovery, cellular large-file
confirmation dialogs, and multi-link batch paste with live progress cards.
Appearance settings cover language, theme mode, AMOLED pure-black, up to 32
saved custom theme colors, 4 color styles, Material You dynamic color, 3 glass
modes, `0.85`–`1.4` text scaling and mini screen previews. The root Settings
page has eleven destinations across five sections. Download preferences group
content, task limits, Wi-Fi and metered data rules, and incoming shares.
Proxy and site sign-in have separate destinations. Privacy & Backup includes
clipboard detection, history and migration. About & Feedback contains app
updates, feedback links, redacted diagnostics and licenses. Engine updates
are under Download engine. Search accepts aliases and opens the matching control, expanding
advanced yt-dlp arguments when needed. Floating notices
(`showAppNotice`), rounded progress bars (`AppProgressBar`), tiered action
chips (`AppActionChip`) and icon-grouped detail sheets unify interaction
feedback across all pages. History cards drop their standalone glass border to
match Downloads, surface concise spec and timestamp metadata (marking missing
files and fading their cover), overlay a subtle play/gallery badge on openable
covers, move actions into a top-right `⋮` menu shared with long press, and show
inline error + `重试`/`删除` chips only on failed entries; `ScrollingSegments`
clips horizontal filter bars to a full pill with dynamic 20px edge scroll fades.
Completed and failed download cards expose direct media/share/recovery controls.
The current Flutter/Android version configuration is `2.0.0+14` (with
`appVersion` read dynamically from native `BuildConfig.VERSION_NAME`).

For the implementation timeline, legacy Compose removal, rollback packages and
verified checks, see [Flutter migration](../docs/archive/development/android-flutter-migration.md),
[October feedback fixes](../docs/archive/development/android-flutter-feedback-20261026.md),
[startup theme fix](../docs/archive/development/android-startup-theme-20261027.md)
and [Douyin watermark fallback fix](../docs/archive/development/android-douyin-watermark-fallback-20261225.md).
[Android CHANGELOG](../android/CHANGELOG.md) includes the unreleased 2.0.0 changes.
At `c714ba0`, 111 Flutter tests and 242 Android unit tests passed. Flutter
analysis reported no issues and the Debug APK built successfully. See the
[Android development log](../docs/archive/Android开发记录.md#android-170-本地验证)
for the scope of those checks.

At `1c3131c` (2026-12-25), 237 Android unit tests (31 suites), 91 Flutter
tests, 28 Douyin JS tests, `flutter analyze --no-pub lib test` (0 issues) and
`:app:lintDebug` (0 errors, 50 non-blocking warnings) passed.
