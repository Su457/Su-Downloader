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
The debug-only preview currently launches with
`adb shell am start -n com.su.downloader/.FlutterPreviewActivity`.
