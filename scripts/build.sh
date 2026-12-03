#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$(readlink -f "$0")")/.."

if [ -x "$HOME/.claude/skills/android-dev/scripts/wsl-gradle.sh" ]; then
  exec "$HOME/.claude/skills/android-dev/scripts/wsl-gradle.sh" assembleDebug "$@"
fi

exec ./gradlew assembleDebug "$@"
