#!/usr/bin/env sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
cd "$ROOT"
sh scripts/compile-main.sh
OUT=build/classes/test
rm -rf "$OUT"
mkdir -p "$OUT"
find src/test/java -name '*.java' -print | sort > build/test-sources.txt
javac -encoding UTF-8 -Xlint:all -cp build/classes/main -d "$OUT" @build/test-sources.txt
