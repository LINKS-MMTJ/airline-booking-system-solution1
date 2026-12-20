@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0"

call "%~dp0build.bat"
if errorlevel 1 exit /b 1

echo [TEST] Compiling and running integration self-test...
if not exist build\test-classes mkdir build\test-classes
dir /s /b src\test\java\*.java > build\test-sources.txt
javac -encoding UTF-8 --release 21 -cp "build\classes;lib\*" -d build\test-classes @build\test-sources.txt
if errorlevel 1 (
  echo [TEST BUILD FAILED]
  exit /b 1
)

java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -cp "build\classes;build\test-classes;lib\*" com.airline.SelfTest
endlocal
