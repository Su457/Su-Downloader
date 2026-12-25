@echo off
rem Su Downloader one-click release packaging
setlocal
cd /d "%~dp0"
if not exist "dist" mkdir "dist"

echo ============================================================
echo  Su Downloader - building signed release APK ...
echo ============================================================

call "%~dp0build.bat" :app:assembleRelease --console=plain
if errorlevel 1 (
    echo.
    echo [FAILED] build error, see messages above
    pause
    exit /b 1
)

if not exist "app\build\outputs\apk\release\app-release.apk" (
    echo [FAILED] Signed app-release.apk missing. Configure signing using android/keystore.properties.example.
    exit /b 1
)

rem Use the version embedded in this release, including any version suffix.
powershell.exe -NoProfile -NonInteractive -Command ^
    "$ErrorActionPreference = 'Stop';" ^
    "$dir = 'app\build\outputs\apk\release';" ^
    "$meta = Get-Content -LiteralPath (Join-Path $dir 'output-metadata.json') -Raw -Encoding UTF8 | ConvertFrom-Json;" ^
    "if ($meta.elements[0].outputFile -ne 'app-release.apk') { throw 'Unsigned release. See android/keystore.properties.example' };" ^
    "$version = [string]$meta.elements[0].versionName;" ^
    "if ($version -notmatch '^[a-z0-9][a-z0-9._+-]*$') { throw 'Missing or invalid APK version' };" ^
    "$dest = Join-Path (Get-Location) ('dist\SuDownloader-Flutter-v' + $version + '.apk');" ^
    "Copy-Item -LiteralPath (Join-Path $dir 'app-release.apk') -Destination $dest -Force;" ^
    "Write-Host '[DONE] APK ready:' $dest"
if errorlevel 1 (
    echo [FAILED] Could not read the release version or copy the APK to dist.
    pause
    exit /b 1
)

echo ============================================================
echo  Updates com.su.downloader.preview in place. Keep the installed app and its data.
echo ============================================================
pause
