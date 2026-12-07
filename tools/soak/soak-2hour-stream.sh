#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=common.sh
source "${SCRIPT_DIR}/common.sh"

SERIAL=""
REMOTE_PORT=27183
LOCAL_PORT=27183
DURATION_SECONDS=7200
INTERVAL_SECONDS=60
MONITOR_ONLY=false
OUT_CSV="${SCRIPT_DIR}/soak-2hour-stream.csv"

while [[ $# -gt 0 ]]; do
  case "$1" in
    -s|--serial) SERIAL="$2"; shift 2 ;;
    --remote-port) REMOTE_PORT="$2"; shift 2 ;;
    --local-port) LOCAL_PORT="$2"; shift 2 ;;
    --duration-seconds) DURATION_SECONDS="$2"; shift 2 ;;
    --interval-seconds) INTERVAL_SECONDS="$2"; shift 2 ;;
    --monitor-only) MONITOR_ONLY=true; shift ;;
    --out) OUT_CSV="$2"; shift 2 ;;
    -h|--help)
      echo "Usage: echo <64-hex-secret> | $0 [-s SERIAL] [--duration-seconds 7200] [--interval-seconds 60] [--monitor-only] [--out FILE]"
      exit 0
      ;;
    *)
      echo "Unknown option: $1" >&2
      exit 1
      ;;
  esac
done

HEX_SECRET=""
if [[ "$MONITOR_ONLY" == "false" ]]; then
  IFS= read -r HEX_SECRET || true
  if [[ ${#HEX_SECRET} -ne 64 ]]; then
    echo "Expected 64-character hex secret on stdin (or pass --monitor-only)." >&2
    exit 1
  fi
fi

resolve_adb_args "$SERIAL"
CLIENT_PID=""
cleanup() {
  unset HEX_SECRET
  if [[ -n "$CLIENT_PID" ]]; then
    kill "$CLIENT_PID" >/dev/null 2>&1 || true
  fi
  if [[ "$MONITOR_ONLY" == "false" ]]; then
    adb "${ADB_ARGS[@]}" forward --remove "tcp:${LOCAL_PORT}" >/dev/null 2>&1 || true
  fi
}
trap cleanup EXIT

server_pid="$(find_server_pid || true)"
if [[ -z "$server_pid" ]]; then
  echo "VeloCast server process not found on device." >&2
  exit 1
fi

if [[ "$MONITOR_ONLY" == "false" ]]; then
  adb "${ADB_ARGS[@]}" forward "tcp:${LOCAL_PORT}" "tcp:${REMOTE_PORT}"
  printf '%s\n' "$HEX_SECRET" | java "${SCRIPT_DIR}/VeloCastCycleClient.java" \
    --host 127.0.0.1 \
    --port "$LOCAL_PORT" \
    --duration-seconds "$DURATION_SECONDS" \
    --secret-stdin &
  CLIENT_PID=$!
fi

echo "elapsed_s,timestamp,alive,fd_count,threads,vm_rss_kb,virtual_displays,codecs,battery_pct,battery_temp_c,thermal_status" > "$OUT_CSV"

start_epoch=$(date +%s)
end_epoch=$((start_epoch + DURATION_SECONDS))
severe_thermal=0

while [[ $(date +%s) -lt $end_epoch ]]; do
  now=$(date +%s)
  elapsed=$((now - start_epoch))
  snap="$(collect_resource_snapshot "$server_pid")"
  echo "${elapsed},$(date -Iseconds),${snap}" >> "$OUT_CSV"
  IFS=',' read -r alive _ _ _ _ _ _ _ thermal <<< "$snap"
  echo "t=${elapsed}s ${snap}"
  if [[ "$alive" != "1" ]]; then
    echo "FAIL: server died at elapsed=${elapsed}s" >&2
    exit 1
  fi
  if [[ "$thermal" =~ ^[0-9]+$ && "$thermal" -ge 3 ]]; then
    severe_thermal=1
  fi
  if [[ -n "$CLIENT_PID" ]] && ! kill -0 "$CLIENT_PID" 2>/dev/null; then
    wait "$CLIENT_PID" || exit 1
    break
  fi
  sleep "$INTERVAL_SECONDS"
done

if [[ -n "$CLIENT_PID" ]]; then
  wait "$CLIENT_PID"
fi

if [[ $severe_thermal -ne 0 ]]; then
  echo "WARN: thermal_status >= 3 (SEVERE) observed during soak; inspect ${OUT_CSV}" >&2
  exit 1
fi
echo "PASS: ${DURATION_SECONDS}s stream soak complete. Log: ${OUT_CSV}"
