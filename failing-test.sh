#!/usr/bin/env sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
cd "$ROOT"
sh scripts/compile-tests.sh
exec java -cp build/classes/main:build/classes/test ledger.FailingDesignTension "$@"
