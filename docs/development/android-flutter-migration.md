# Android Flutter UI migration

Baseline: `97f2c3e` / `backup/android-pre-flutter-20261025-97f2c3e`.

Rollback APK: `android/dist/SuDownloader-pre-flutter-97f2c3e.apk` (ignored build artifact).
SHA-256: `e21ab327f5d1676d7925b9edd62502d000e47744bd570f29ab0a83402061fb8f`.

The baseline Gradle test/release build succeeded using existing incremental outputs. The user has already installed and tested the previous version. No Android device is currently connected.

UI reference: FlClash v0.9.2, commit `7fd417fb9a9a277c6a9339a8ac87f907df7c25f7`. Flutter SDK: 3.47.6. Android keeps ownership of downloads, persistence, cookies, proxy policy and foreground services.

Implementation and validation results will be recorded here as the migration proceeds.
