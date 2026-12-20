#!/usr/bin/env bash
# Run script for Git Bash (Windows), Linux and macOS.
set -euo pipefail
cd "$(dirname "$0")"

case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) SEP=";" ;;
  *) SEP=":" ;;
esac

if [ ! -f build/classes/com/airline/Launcher.class ]; then
  ./build.sh
fi

exec java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 \
  -cp "build/classes${SEP}lib/*" com.airline.Launcher "$@"
