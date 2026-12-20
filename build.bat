@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0"

echo [1/2] Compiling Java sources...
if not exist build\classes mkdir build\classes
dir /s /b src\main\java\*.java > build\sources.txt
javac -encoding UTF-8 --release 21 -cp "lib\h2-2.2.224.jar" -d build\classes @build\sources.txt
if errorlevel 1 (
  echo [BUILD FAILED] Please check that JDK 21 is installed and on PATH.
  exit /b 1
)

echo [2/2] Copying web resources...
xcopy /E /I /Y src\main\resources\* build\classes\ >nul

echo [BUILD OK] Output: build\classes
endlocal
