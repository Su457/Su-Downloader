# Su Downloader Android Flutter UI

Flutter **3.47.6**, Dart **3.13.5**. The SDK checkout lives in ignored
`android/tools/flutter`; see `.flutter-version`. Keep `pubspec.lock` committed.

For a fresh checkout, install the pinned official Flutter tag:
`git -c core.longpaths=true clone --branch 3.47.6 --depth 1 https://github.com/flutter/flutter.git android/tools/flutter`.
Run `android/build.bat assembleDebug` from the existing Android build entry.
The script resolves the Flutter module before invoking Gradle. SDK/tool/cache
directories and APKs are ignored.

UI: pinned FlClash v0.9.2 common components and shader in
`packages/flclash_ui` (GPL-3.0). Attribution and local changes are documented
in its `UPSTREAM.md`. The matching dynamic_color 2.1.0 Dart/Android sources
are unchanged; its local Android build adapter is documented separately.

Kotlin owns all download, history, configuration, cookie and file operations.
MethodChannel: `com.su.downloader/ui`; EventChannel:
`com.su.downloader/ui_events`. Events begin with a complete snapshot, have
monotonic revisions, publish state transitions immediately and combine
progress updates within 100 ms. Reattaching the UI resynchronizes state.
Destructive file commands accept record IDs only.

Checks: `flutter analyze`, `flutter test`, and Android
`build.bat testDebugUnitTest assembleDebug`.

Run `android/封装.bat` to build the signed Flutter release at
`android/dist/SuDownloader-Flutter-v<versionName>.apk`. The script reads the
version from the release output metadata. The launcher displays `Su Downloader`.
The release keeps the former Flutter preview ID `com.su.downloader.preview`
and signing key so an in-place update retains its data. The original Compose
app (`com.su.downloader`) keeps its own data.

The debug VM exposes `ext.su.bridge` behind the compile-time `kDebugMode`
constant; AOT release builds remove it. `tool/android_bridge_smoke.py`
uses it to exercise the real native channels on an isolated emulator only.

## UI and development history

The three destinations (downloads, history, settings) stay mounted under
`NavigationDock` with configurable fade/slide transition animations. Appearance
settings cover theme mode, AMOLED pure-black, up to 32 saved custom theme
colors, 4 color styles, Material You dynamic color, 3 glass modes, `0.85`–`1.4`
text scaling and mini screen previews. History uses its own `PageView` and
scrolling segmented control with a stretchy indicator, preserving search state
and each category's scroll position. Download and history cards share the
long-press menu; the new-task sheet restores a single-line URL field with a
paste button, optional clipboard link suggestion when empty, a categorized
`_ParseFailureCard` with contextual quick actions and expandable details, and
a one-shot HD re-parse button for Douyin fast-mode video results. Login pages
show per-site local credential status, expiry warnings, scoped clearing and use
`EagerGestureRecognizer` so WebView drags and pinch-zoom do not trigger page
back gestures. The current Flutter/Android version configuration is `1.6.3+12`.

For the implementation timeline, legacy Compose removal, rollback packages and
verified checks, see [Flutter migration](../docs/development/android-flutter-migration.md),
[October feedback fixes](../docs/development/android-flutter-feedback-20261026.md)
and [startup theme fix](../docs/development/android-startup-theme-20261027.md).
[Android CHANGELOG](../android/CHANGELOG.md) records user-visible changes up to
`aa1671f` (2026-12-22). The `aa1671f` offline suite passes 44 Flutter tests
(with zero `flutter analyze --no-pub` issues under `lib/` and `test/`), 136
Kotlin unit tests and 28 Douyin JS tests; the October check results apply to
their respective preview builds.
