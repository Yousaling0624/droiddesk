#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$(readlink -f "$0")")/.."

APP="app/build/outputs/apk/debug/app-debug.apk"

if [ "${1:-}" != "--no-build" ]; then
  scripts/build.sh
fi

adb devices -l
[ -f "$APP" ] || { echo "missing $APP" >&2; exit 1; }

# One APK: desktop shell + LSPosed hooks.
adb install -r -d -t "$APP"

# Overlay permission for the future system-level taskbar.
adb shell appops set com.droiddesk SYSTEM_ALERT_WINDOW allow || true

# Start the desktop.
adb shell am start -W -n com.droiddesk/.MainActivity

cat <<'EOF'

DroidDesk installed.

Next:
  1. Open LSPosed Manager and enable "DroidDesk" (scope: System Framework).
  2. Reboot, then open DroidDesk -> Settings -> "一键安装并配置".
     (scripts/setup-device.sh is only a headless fallback for adb provisioning.)
  3. Set DroidDesk as the default Home if desired:
       adb shell cmd package set-home-activity com.droiddesk/.MainActivity
EOF
