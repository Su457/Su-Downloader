@echo off
call "%~dp0env.bat" >nul
cd /d "%~dp0"
if not defined PUB_HOSTED_URL set PUB_HOSTED_URL=https://pub.flutter-io.cn
if not defined FLUTTER_STORAGE_BASE_URL set FLUTTER_STORAGE_BASE_URL=https://storage.flutter-io.cn
set FLUTTER_SUPPRESS_ANALYTICS=true
pushd "%~dp0..\flutter_ui"
call "%~dp0tools\flutter\bin\flutter.bat" pub get
if errorlevel 1 (popd & exit /b 1)
popd
call gradle --init-script "%~dp0gradle\flutter-repositories.init.gradle" %*
