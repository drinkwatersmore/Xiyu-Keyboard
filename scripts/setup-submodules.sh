#!/usr/bin/env bash
# Compatibility entry point for Linux, WSL and Git Bash. Python also supports native Windows.
set -euo pipefail
script="$(cd "$(dirname "$0")" && pwd)/setup-submodules.py"
if command -v python3 >/dev/null 2>&1; then
  exec python3 "$script" "$@"
elif command -v py >/dev/null 2>&1; then
  exec py -3 "$script" "$@"
fi
exec python "$script" "$@"
