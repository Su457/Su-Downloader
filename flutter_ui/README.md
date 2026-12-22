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
