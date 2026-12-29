@echo off
rem MetroAndroid/build.bat -- Windows double-click wrapper for build.sh
setlocal
set "ROOT=%~dp0"
set "SH=%ROOT:\=/%build.sh"

if defined BASH (
  "%BASH%" "%SH%" %*
  exit /b %ERRORLEVEL%
)

for %%B in (
  "C:\Program Files\Git\bin\bash.exe"
  "C:\Program Files\Git\usr\bin\bash.exe"
  "C:\Program Files (x86)\Git\bin\bash.exe"
  "C:\msys64\usr\bin\bash.exe"
) do (
  if exist %%~B (
    "%%~B" "%SH%" %*
    exit /b %ERRORLEVEL%
  )
)

where bash >nul 2>nul
if %ERRORLEVEL% EQU 0 (
  bash "%SH%" %*
  exit /b %ERRORLEVEL%
)

echo [build] bash not found. Install Git Bash / MSYS2 or run build.sh in Git Bash.
exit /b 2
