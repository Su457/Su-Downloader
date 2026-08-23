@echo off
rem Su Downloader one-click release packaging (portable toolchain in android\tools)
setlocal
call "%~dp0env.bat" >nul
cd /d "%~dp0"
if not exist "dist" mkdir "dist"

echo ============================================================
echo  Su Downloader - building signed release APK ...
echo ============================================================

call gradle assembleRelease --console=plain
if errorlevel 1 (
    echo.
    echo [FAILED] build error, see messages above
    pause
    exit /b 1
)

copy /y "app\build\outputs\apk\release\app-release.apk" "dist\SuDownloader-v1.1.0.apk" >nul
if not exist "dist\SuDownloader-v1.1.0.apk" (
    echo [FAILED] copy to dist failed
    pause
    exit /b 1
)

echo ============================================================
echo  [DONE] APK ready:
echo  %~dp0dist\SuDownloader-v1.1.0.apk
echo  Install it over the old one (same signing key = upgrade)
echo ============================================================
pause
