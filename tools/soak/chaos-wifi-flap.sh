#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=common.sh
source "${SCRIPT_DIR}/common.sh"

SERIAL=""
CYCLES=10
DOWN_SECONDS=5
UP_WAIT_SECONDS=15
OUT_CSV="${SCRIPT_DIR}/chaos-wifi-flap.csv"

while [[ $# -gt 0 ]]; do
  case "$1" in
    -s|--serial) SERIAL="$2"; shift 2 ;;
    --cycles) CYCLES="$2"; shift 2 ;;
    --down-seconds) DOWN_SECONDS="$2"; shift 2 ;;
    --up-wait-seconds) UP_WAIT_SECONDS="$2"; shift 2 ;;
    --out) OUT_CSV="$2"; shift 2 ;;
    -h|--help)
      echo "Usage: $0 [-s SERIAL] [--cycles 10] [--down-seconds 5] [--up-wait-seconds 15] [--out FILE]"
      exit 0
      ;;
    *)
      echo "Unknown option: $1" >&2
      exit 1
      ;;
  esac
done

resolve_adb_args "$SERIAL"
cleanup() {
  adb "${ADB_ARGS[@]}" shell svc wifi enable >/dev/null 2>&1 || true
}
trap cleanup EXIT

echo "cycle,timestamp,down_seconds,recovery_ms,wlan_ip,server_alive" > "$OUT_CSV"

for ((c = 1; c <= CYCLES; c++)); do
  ts="$(date -Iseconds)"
  echo "==> Wi-Fi flap cycle ${c}/${CYCLES} (off for ${DOWN_SECONDS}s)"
  adb "${ADB_ARGS[@]}" shell svc wifi disable
  sleep "$DOWN_SECONDS"

  start_ms=$(($(date +%s%N) / 1000000))
  adb "${ADB_ARGS[@]}" shell svc wifi enable

  wlan_ip=""
  deadline=$(( $(date +%s) + UP_WAIT_SECONDS ))
  while [[ $(date +%s) -lt $deadline ]]; do
    wlan_ip=$(adb "${ADB_ARGS[@]}" shell "ip -4 addr show wlan0 2>/dev/null | awk '/inet /{print \$2; exit}'" | cut -d/ -f1 | tr -d '\r\n ')
    if [[ -n "$wlan_ip" ]]; then
      break
    fi
    sleep 0.5
  done
  end_ms=$(($(date +%s%N) / 1000000))
  recovery_ms=$((end_ms - start_ms))

  pid="$(find_server_pid || true)"
  alive="0"
  [[ -n "$pid" ]] && alive="1"

  echo "${c},${ts},${DOWN_SECONDS},${recovery_ms},${wlan_ip:-none},${alive}" >> "$OUT_CSV"
  echo "    recovered_ms=${recovery_ms} ip=${wlan_ip:-none} server_alive=${alive}"
  if [[ -z "$wlan_ip" ]]; then
    echo "Wi-Fi failed to acquire IP within ${UP_WAIT_SECONDS}s on cycle ${c}" >&2
    exit 1
  fi
  sleep 2
done

echo "Wi-Fi flap chaos complete. Log: ${OUT_CSV}"
