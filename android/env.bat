@echo off
rem Prefer each portable tool independently, keeping the system defaults for missing tools.
set "ROOT=%~dp0"
if exist "%ROOT%tools\jdk\jdk-21.0.12.1+1\bin\java.exe" set "JAVA_HOME=%ROOT%tools\jdk\jdk-21.0.12.1+1"
if defined JAVA_HOME set "PATH=%JAVA_HOME%\bin;%PATH%"

if exist "%ROOT%tools\android-sdk\" set "ANDROID_HOME=%ROOT%tools\android-sdk"
if not defined ANDROID_HOME if defined ANDROID_SDK_ROOT set "ANDROID_HOME=%ANDROID_SDK_ROOT%"
if defined ANDROID_HOME (
    set "ANDROID_SDK_ROOT=%ANDROID_HOME%"
    set "PATH=%ANDROID_HOME%\platform-tools;%PATH%"
)

if exist "%ROOT%tools\gradle-home\" set "GRADLE_USER_HOME=%ROOT%tools\gradle-home"
if exist "%ROOT%tools\gradle\gradle-9.7.1\bin\gradle.bat" (
    set "PATH=%ROOT%tools\gradle\gradle-9.7.1\bin;%PATH%"
    set "SU_GRADLE=%ROOT%tools\gradle\gradle-9.7.1\bin\gradle.bat"
) else if exist "%ROOT%gradlew.bat" (
    set "SU_GRADLE=%ROOT%gradlew.bat"
) else (
    set "SU_GRADLE=gradle"
)
if exist "%ROOT%tools\flutter\bin\flutter.bat" set "PATH=%ROOT%tools\flutter\bin;%PATH%"
echo [Su Downloader] env ready
