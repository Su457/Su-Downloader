# Su Downloader Android Flutter UI

This module supplies the Android interface. Kotlin owns downloads, persistence, credentials, file operations and foreground services. See the [architecture](../docs/架构说明.md) for the bridge contract and the [migration decision](../docs/decisions/android-flutter-migration.md) for upgrade compatibility.

## SDK and setup

Use the Flutter tag in [.flutter-version](.flutter-version). The Android build expects the SDK at `android/tools/flutter`. On a fresh checkout, run these commands in PowerShell from the repository root after preparing the [Android toolchain](../android/README.md).

```powershell
$tag = (Get-Content -Raw .\flutter_ui\.flutter-version).Trim()
git -c core.longpaths=true clone --branch $tag --depth 1 https://github.com/flutter/flutter.git android/tools/flutter
.\android\build.bat assembleDebug
```

The build script runs `flutter pub get` before Gradle includes the generated Android module. Keep [pubspec.lock](pubspec.lock) under version control. Local SDKs, caches and generated host files stay out of Git.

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

For changes to native commands or snapshots, see the [Android checks](../android/README.md) and [bridge contract tests](../android/app/src/test/java/com/su/downloader/platform/UiBridgeContractTest.kt).

[android_bridge_smoke.py](tool/android_bridge_smoke.py) uses the debug-only `ext.su.bridge` VM extension and a local HTTP server serving `sample.mp4`. **Use an isolated emulator with a Debug APK and disposable data only.** It changes settings, downloads media and exercises deletion of both history records and files.

## Vendored components

Keep attribution, licenses and local changes with each package. See [FlClash shared UI](packages/flclash_ui/UPSTREAM.md) for the imported widgets and shaders, and [dynamic_color](packages/dynamic_color/UPSTREAM.md) for the Android build adapter. The full upstream client and its development rules are outside this module.

## UI and development history

> Snapshot of the implementation and test results at `c390c73` (2026-12-22).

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
verified checks, see [Flutter migration](../docs/archive/development/android-flutter-migration.md),
[October feedback fixes](../docs/archive/development/android-flutter-feedback-20261026.md)
and [startup theme fix](../docs/archive/development/android-startup-theme-20261027.md).
[Android CHANGELOG](../android/CHANGELOG.md) records user-visible changes up to
`c390c73` (2026-12-22). The `c390c73` offline suite passes 44 Flutter tests
(with zero `flutter analyze --no-pub` issues under `lib/` and `test/`), 140
Kotlin unit tests and 28 Douyin JS tests; the October check results apply to
their respective preview builds.
