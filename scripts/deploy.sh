#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$(readlink -f "$0")")/.."

APP="app/build/outputs/apk/debug/app-debug.apk"
HOOKS="privileged/build/outputs/apk/debug/privileged-debug.apk"

if [ "${1:-}" != "--no-build" ]; then
  scripts/build.sh
fi

adb devices -l
[ -f "$APP" ] || { echo "missing $APP" >&2; exit 1; }
[ -f "$HOOKS" ] || { echo "missing $HOOKS" >&2; exit 1; }

adb install -r -d -t "$APP"
adb install -r -d -t "$HOOKS"

# Overlay permission for the future system-level taskbar.
adb shell appops set com.droiddesk SYSTEM_ALERT_WINDOW allow || true

# Start the desktop.
adb shell am start -W -n com.droiddesk/.MainActivity

cat <<'EOF'

DroidDesk installed.

Next:
  1. Open LSPosed Manager and enable "DroidDesk Hooks" (scope: System Framework).
  2. Reboot, then set DroidDesk as the default Home if desired:
       adb shell cmd package set-home-activity com.droiddesk/.MainActivity
  3. Run scripts/setup-device.sh to enable freeform + Anland auto_attach.
EOF
