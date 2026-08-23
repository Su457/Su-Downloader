@echo off
rem Su Downloader Android build environment (portable, all inside android\tools)
set "ROOT=%~dp0"
set "JAVA_HOME=%ROOT%tools\jdk\jdk-21.0.12.1+1"
set "ANDROID_HOME=%ROOT%tools\android-sdk"
set "ANDROID_SDK_ROOT=%ROOT%tools\android-sdk"
set "GRADLE_USER_HOME=%ROOT%tools\gradle-home"
set "PATH=%JAVA_HOME%\bin;%ANDROID_HOME%\platform-tools;%ROOT%tools\gradle\gradle-9.7.1\bin;%PATH%"
echo [Su Downloader] env ready: JDK 21 / Android SDK 36 / Gradle 9.7.1
