#!/usr/bin/env sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
cd "$ROOT"
OUT=build/classes/main
rm -rf "$OUT"
mkdir -p "$OUT"
find src/main/java -name '*.java' -print | sort > build/main-sources.txt
javac -encoding UTF-8 -Xlint:all -d "$OUT" @build/main-sources.txt
