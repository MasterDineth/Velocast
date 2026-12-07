#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=common.sh
source "${SCRIPT_DIR}/common.sh"

SERIAL=""
ROTATIONS=50
DELAY_SEC="0.75"
OUT_CSV="${SCRIPT_DIR}/chaos-rotation-50.csv"

while [[ $# -gt 0 ]]; do
  case "$1" in
    -s|--serial) SERIAL="$2"; shift 2 ;;
    --rotations) ROTATIONS="$2"; shift 2 ;;
    --delay-sec) DELAY_SEC="$2"; shift 2 ;;
    --out) OUT_CSV="$2"; shift 2 ;;
    -h|--help)
      echo "Usage: $0 [-s SERIAL] [--rotations 50] [--delay-sec 0.75] [--out FILE]"
      exit 0
      ;;
    *)
      echo "Unknown option: $1" >&2
      exit 1
      ;;
  esac
done

resolve_adb_args "$SERIAL"

orig_accel=$(adb "${ADB_ARGS[@]}" shell settings get system accelerometer_rotation | tr -d '\r\n ')
orig_user=$(adb "${ADB_ARGS[@]}" shell settings get system user_rotation | tr -d '\r\n ')

restore_rotation() {
  if [[ -n "$orig_user" && "$orig_user" != "null" ]]; then
    adb "${ADB_ARGS[@]}" shell settings put system user_rotation "$orig_user" >/dev/null 2>&1 || true
  fi
  if [[ -n "$orig_accel" && "$orig_accel" != "null" ]]; then
    adb "${ADB_ARGS[@]}" shell settings put system accelerometer_rotation "$orig_accel" >/dev/null 2>&1 || true
  fi
}
trap restore_rotation EXIT

adb "${ADB_ARGS[@]}" shell settings put system accelerometer_rotation 0

echo "step,rotation,timestamp,alive,fd_count,threads,vm_rss_kb,virtual_displays,codecs,battery_pct,battery_temp_c,thermal_status" > "$OUT_CSV"

baseline_pid="$(find_server_pid || true)"
baseline_snap="$(collect_resource_snapshot "$baseline_pid")"
echo "0,init,$(date -Iseconds),${baseline_snap}" >> "$OUT_CSV"

for ((i = 1; i <= ROTATIONS; i++)); do
  rot=$((i % 4))
  adb "${ADB_ARGS[@]}" shell settings put system user_rotation "$rot"
  sleep "$DELAY_SEC"

  if (( i % 10 == 0 || i == ROTATIONS )); then
    pid="$(find_server_pid || true)"
    snap="$(collect_resource_snapshot "$pid")"
    echo "${i},${rot},$(date -Iseconds),${snap}" >> "$OUT_CSV"
    echo "Rotation ${i}/${ROTATIONS} -> rot=${rot} snapshot=${snap}"
    if [[ -n "$baseline_pid" && -z "$pid" ]]; then
      echo "Server died during rotation cycle ${i}" >&2
      exit 1
    fi
  fi
done

echo "Rotation chaos (${ROTATIONS}x) complete. Log: ${OUT_CSV}"
