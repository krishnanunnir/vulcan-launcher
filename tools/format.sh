#!/bin/sh
# Formats every Kotlin file (ktfmt, kotlinlang style, 120 columns from .editorconfig). `tools/format.sh --check`
# changes nothing and fails if a file needs formatting. Needs `brew install ktfmt`.
cd "$(dirname "$0")/.." || exit 1
[ "$1" = "--check" ] && set -- --dry-run --set-exit-if-changed || set --
find app/src -name '*.kt' -print0 | xargs -0 ktfmt --kotlinlang-style --enable-editorconfig "$@"
