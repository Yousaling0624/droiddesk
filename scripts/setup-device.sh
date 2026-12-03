#!/usr/bin/env bash
# Headless fallback for first-time provisioning over adb.
# Normal installs no longer need this: DroidDesk -> Settings -> "一键安装并配置"
# installs the Anland components and runs the same steps in-app through su.
set -euo pipefail

RESTART_ANLAND=1
for arg in "$@"; do
  case "$arg" in
    --no-restart) RESTART_ANLAND=0 ;;
    -h|--help)
      echo "usage: $0 [--no-restart]"
      exit 0
      ;;
  esac
done

adb wait-for-device
echo "== device =="
adb shell getprop ro.product.device
adb shell getprop ro.build.version.release
adb shell getprop ro.build.version.sdk
adb shell getprop ro.product.cpu.abi

echo
echo "== root =="
if ! adb shell su -c id 2>/dev/null | grep -q 'uid=0'; then
  echo "root check failed: 'su -c id' did not return uid=0" >&2
  exit 2
fi
echo "root OK"

echo
echo "== freeform settings =="
adb shell settings put global enable_freeform_support 1
adb shell settings put global force_resizable_activities 1
echo "enable_freeform_support=$(adb shell settings get global enable_freeform_support)"
echo "force_resizable_activities=$(adb shell settings get global force_resizable_activities)"

echo
echo "== desktop hints =="
adb shell getprop ro.build.characteristics || true
adb shell dumpsys window 2>/dev/null | grep -i -m 3 -E 'desktop|freeform' || true

echo
echo "== droidspaces =="
if adb shell su -c 'command -v droidspaces' >/dev/null 2>&1; then
  adb shell su -c 'droidspaces show --format' || true
else
  echo "droidspaces not found in root PATH" >&2
fi

echo
echo "== anland =="
if adb shell pm list packages 2>/dev/null | grep -q 'com.anlandnext'; then
  echo "host APK: OK"
else
  echo "host APK com.anlandnext: MISSING (need Anland 6.x)" >&2
fi

if adb shell su -c 'test -d /data/adb/modules/anland-awl'; then
  echo "module dir: OK"
  adb shell su -c '
    cfg=/data/adb/modules/anland-awl/config.json
    if [ -f "$cfg" ]; then
      if grep -q "\"auto_attach\"" "$cfg"; then
        sed -i "s/\"auto_attach\"[[:space:]]*:[[:space:]]*0/\"auto_attach\": 1/" "$cfg"
      else
        sed -i "s/}/, \"auto_attach\": 1 }/" "$cfg"
      fi
      echo "auto_attach: $(grep -o "\"auto_attach\"[[:space:]]*:[[:space:]]*[01]" "$cfg" || true)"
    else
      echo "config.json missing" >&2
    fi
  '
  if [ "$RESTART_ANLAND" = 1 ]; then
    echo "restarting anland daemon..."
    # [w] prevents pkill from matching the shell that runs this command.
    adb shell su -c 'pkill -f "[w]aylandbridge" 2>/dev/null; sh /data/adb/modules/anland-awl/service.sh' || true
  else
    echo "daemon not restarted (--no-restart); auto_attach applies on next start"
  fi
else
  echo "module dir /data/adb/modules/anland-awl: MISSING" >&2
fi

echo
echo "== done =="
cat <<'EOF'
Next:
  - Install DroidDesk: scripts/deploy.sh
  - Enable the DroidDesk module in LSPosed Manager, then reboot.
  - Open DroidDesk -> Settings -> "一键安装并配置" (installs Anland + same steps, no adb needed).
  - If crDroid does not enter desktop mode on its own, test:
      adb shell su -c 'setprop persist.wm.debug.force_desktop_first_on_default_display_for_testing true'
      adb reboot
    (debug property; remove it if the device behaves badly)
EOF
