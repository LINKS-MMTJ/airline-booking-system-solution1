@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0"

powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0tools\bootstrap.ps1" -AppArgs "%*"
if errorlevel 1 (
  echo.
  echo [Start.bat] Startup did not complete. Please read the messages above.
  pause
)
endlocal
