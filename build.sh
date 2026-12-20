#!/usr/bin/env bash
# Build script for Git Bash (Windows), Linux and macOS.
set -euo pipefail
cd "$(dirname "$0")"

mkdir -p build/classes
find src/main/java -name '*.java' > build/sources.txt
javac -encoding UTF-8 --release 21 -cp "lib/h2-2.2.224.jar" -d build/classes @build/sources.txt
cp -R src/main/resources/. build/classes/
echo "[BUILD OK] classes are in build/classes"
