@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0"

rem --- Check Java availability and version (JDK 21 required) ---
set "JAVA_VER="
for /f "tokens=3" %%v in ('java -version 2^>^&1 ^| findstr /i "version"') do set "JAVA_VER=%%~v"
echo %JAVA_VER% | findstr /b "21." >nul
if errorlevel 1 (
  echo.
  echo [ERROR] JDK 21 is required to run this program.
  echo Detected Java version: "%JAVA_VER%"
  echo Please install JDK 21 and make sure "java -version" shows 21.x, then run this file again.
  echo.
  pause
  exit /b 1
)

if not exist build\classes\com\airline\Launcher.class (
  call "%~dp0build.bat"
  if errorlevel 1 (
    pause
    exit /b 1
  )
)

java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -cp "build\classes;lib\*" com.airline.Launcher %*
if errorlevel 1 (
  echo.
  echo The program exited with an error. If it was a port conflict, close the previous window and try again.
  pause
)
endlocal
