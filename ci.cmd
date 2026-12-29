@echo off
rem MetroAndroid/ci.cmd -- Windows double-click / cmd wrapper for ci.ps1
setlocal
set "PS1=%~dp0ci.ps1"
powershell -NoProfile -ExecutionPolicy Bypass -File "%PS1%" %*
exit /b %ERRORLEVEL%
