#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=common.sh
source "${SCRIPT_DIR}/common.sh"

SERIAL=""
REMOTE_PORT=27183
LOCAL_PORT=27183
CYCLES=500
BATCH_SIZE=25
MAX_FD_DELTA=16
MAX_THREAD_DELTA=6
OUT_CSV="${SCRIPT_DIR}/soak-connect-disconnect-500.csv"

while [[ $# -gt 0 ]]; do
  case "$1" in
    -s|--serial) SERIAL="$2"; shift 2 ;;
    --remote-port) REMOTE_PORT="$2"; shift 2 ;;
    --local-port) LOCAL_PORT="$2"; shift 2 ;;
    --cycles) CYCLES="$2"; shift 2 ;;
    --out) OUT_CSV="$2"; shift 2 ;;
    -h|--help)
      echo "Usage: echo <64-hex-secret> | $0 [-s SERIAL] [--remote-port 27183] [--local-port 27183] [--cycles 500]"
      exit 0
      ;;
    *)
      echo "Unknown option: $1" >&2
      exit 1
      ;;
  esac
done

IFS= read -r HEX_SECRET || true
if [[ ${#HEX_SECRET} -ne 64 ]]; then
  echo "Expected 64-character hex secret on stdin." >&2
  exit 1
fi

resolve_adb_args "$SERIAL"
cleanup() {
  unset HEX_SECRET
  adb "${ADB_ARGS[@]}" forward --remove "tcp:${LOCAL_PORT}" >/dev/null 2>&1 || true
}
trap cleanup EXIT

adb "${ADB_ARGS[@]}" forward "tcp:${LOCAL_PORT}" "tcp:${REMOTE_PORT}"

server_pid="$(find_server_pid || true)"
if [[ -z "$server_pid" ]]; then
  echo "VeloCast server process not found on device. Start the server before running soak." >&2
  exit 1
fi

echo "cycles_completed,timestamp,alive,fd_count,threads,vm_rss_kb,virtual_displays,codecs,battery_pct,battery_temp_c,thermal_status" > "$OUT_CSV"
base_snap="$(collect_resource_snapshot "$server_pid")"
echo "0,$(date -Iseconds),${base_snap}" >> "$OUT_CSV"
IFS=',' read -r _ base_fd base_threads base_rss base_vd base_codecs _ _ _ <<< "$base_snap"
echo "Baseline pid=${server_pid} fds=${base_fd} threads=${base_threads} vd=${base_vd} codecs=${base_codecs} rss=${base_rss}kB"

completed=0
while [[ $completed -lt $CYCLES ]]; do
  step=$((CYCLES - completed))
  if [[ $step -gt $BATCH_SIZE ]]; then
    step=$BATCH_SIZE
  fi
  printf '%s\n' "$HEX_SECRET" | java "${SCRIPT_DIR}/VeloCastCycleClient.java" \
    --host 127.0.0.1 \
    --port "$LOCAL_PORT" \
    --cycles "$step" \
    --secret-stdin

  completed=$((completed + step))
  snap="$(collect_resource_snapshot "$server_pid")"
  echo "${completed},$(date -Iseconds),${snap}" >> "$OUT_CSV"
  echo "Progress ${completed}/${CYCLES}: ${snap}"
done

sleep 5
final_snap="$(collect_resource_snapshot "$server_pid")"
echo "final,$(date -Iseconds),${final_snap}" >> "$OUT_CSV"
IFS=',' read -r final_alive final_fd final_threads final_rss final_vd final_codecs _ _ _ <<< "$final_snap"

if [[ "$final_alive" != "1" ]]; then
  echo "FAIL: server process exited during ${CYCLES} connect/disconnect cycles" >&2
  exit 1
fi

fd_delta=$((final_fd - base_fd))
thread_delta=$((final_threads - base_threads))
vd_delta=$((final_vd - base_vd))
codec_delta=$((final_codecs - base_codecs))

echo "Leak summary: fd_delta=${fd_delta} thread_delta=${thread_delta} vd_delta=${vd_delta} codec_delta=${codec_delta} rss_kb=${base_rss}->${final_rss}"
if [[ $fd_delta -gt $MAX_FD_DELTA || $thread_delta -gt $MAX_THREAD_DELTA || $vd_delta -gt 0 || $codec_delta -gt 0 ]]; then
  echo "FAIL: resource leak threshold exceeded!" >&2
  exit 1
fi
echo "PASS: ${CYCLES} connect/disconnect cycles completed with no descriptor, thread, VirtualDisplay, or codec leak."
