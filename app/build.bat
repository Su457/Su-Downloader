@echo off
call "%~dp0env.bat" >nul
cd /d "%~dp0"
gradle %*
