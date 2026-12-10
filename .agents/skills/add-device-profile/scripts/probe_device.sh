#!/usr/bin/env bash
set -euo pipefail

# Read-only device probe for BlackBox SRT hardware, ROM, camera, and encoder adaptation.
# Usage: ./probe_device.sh [adb-serial]

SERIAL="${1:-}"
ADB_CMD=(adb)
if [[ -n "$SERIAL" ]]; then
  ADB_CMD+=( -s "$SERIAL" )
fi

if ! "${ADB_CMD[@]}" get-state >/dev/null 2>&1; then
  echo "ERROR: No target ADB device reachable (pass serial if multiple devices are attached)." >&2
  exit 1
fi

echo "=== 1. Device & ROM Properties ==="
"${ADB_CMD[@]}" shell '
for prop in \
  ro.product.manufacturer \
  ro.product.brand \
  ro.product.model \
  ro.product.device \
  ro.soc.model \
  ro.board.platform \
  ro.build.version.sdk \
  ro.build.version.release \
  ro.build.display.id \
  ro.build.version.oplusrom \
  ro.mi.os.version.name \
  ro.miui.ui.version.name; do
  val="$(getprop "$prop")"
  printf "%-28s = %s\n" "$prop" "$val"
done
'

echo
echo "=== 2. Camera Capabilities (zoomRatioRange & EIS) ==="
"${ADB_CMD[@]}" shell '
dumpsys media.camera | grep -A 2 -E "Device [0-9]+ maps to|Device [0-9]+ is|android\.lens\.facing|android\.control\.zoomRatioRange|android\.control\.availableVideoStabilizationModes" | head -n 90
'

echo
echo "=== 3. Vendor Hardware Encoders (/vendor/etc/media_codecs*.xml) ==="
"${ADB_CMD[@]}" shell '
grep -hoE "(c2|OMX)\.[a-zA-Z0-9._-]+" /vendor/etc/media_codecs*.xml 2>/dev/null \
  | grep -iE "encoder|hevc|avc|av1|av01" \
  | sort -u
'

echo
echo "=== 4. Power / Guard Services & CLI Checks ==="
"${ADB_CMD[@]}" shell '
echo "-- Matching system services --"
service list | grep -iE "greeze|smart|process|hans|athena|osense|whetstone|deviceidle" || true
echo "-- deviceidle whitelist sample --"
cmd deviceidle whitelist | head -n 5 || true
echo "-- standby bucket (shell) --"
am get-standby-bucket com.android.shell || true
echo "-- appops AUTO_START vs MIUI 10008 (shell) --"
cmd appops get com.android.shell AUTO_START 2>&1 || true
cmd appops get com.android.shell 10008 2>&1 || true
'
