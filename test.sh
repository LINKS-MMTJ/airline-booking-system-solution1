#!/usr/bin/env bash
# Integration test script for Git Bash (Windows), Linux and macOS.
set -euo pipefail
cd "$(dirname "$0")"

case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) SEP=";" ;;
  *) SEP=":" ;;
esac

./build.sh
mkdir -p build/test-classes
find src/test/java -name '*.java' > build/test-sources.txt
javac -encoding UTF-8 --release 21 -cp "build/classes${SEP}lib/*" -d build/test-classes @build/test-sources.txt
exec java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 \
  -cp "build/classes${SEP}build/test-classes${SEP}lib/*" com.airline.SelfTest
