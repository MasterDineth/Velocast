#!/usr/bin/env bash
set -euo pipefail

HOST_SERIAL=""
VIEWER_SERIAL=""
DURATION_SEC=60
PORT=27183
HOST_IP=""
SKIP_BUILD=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    --host) HOST_SERIAL="$2"; shift 2 ;;
    --viewer) VIEWER_SERIAL="$2"; shift 2 ;;
    --duration) DURATION_SEC="$2"; shift 2 ;;
    --port) PORT="$2"; shift 2 ;;
    --host-ip) HOST_IP="$2"; shift 2 ;;
    --skip-build) SKIP_BUILD=1; shift ;;
    *) echo "Unknown arg: $1" >&2; exit 2 ;;
  esac
done

if [[ -z "$HOST_SERIAL" || -z "$VIEWER_SERIAL" ]]; then
  echo "Usage: $0 --host <serial> --viewer <serial> [--duration 60] [--skip-build]" >&2
  exit 2
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"

if [[ "$SKIP_BUILD" -eq 0 ]]; then
  (cd "$REPO_ROOT" && ./gradlew :server-core:assembleDexJar :app-viewer:assembleDebug :app-host:assembleDebug --console=plain)
fi

if [[ -z "$HOST_IP" ]]; then
  HOST_IP="$(adb -s "$HOST_SERIAL" shell ip -o -4 addr show wlan0 | awk '{for(i=1;i<=NF;i++) if($i=="inet") {sub(/\/.*/,"",$(i+1)); print $(i+1); exit}}')"
  if [[ -z "$HOST_IP" ]]; then
    HOST_IP="$(adb -s "$HOST_SERIAL" shell ip route get 1.1.1.1 | awk '{for(i=1;i<=NF;i++) if($i=="src") print $(i+1); exit}')"
  fi
fi

adb -s "$HOST_SERIAL" push "$REPO_ROOT/server-core/build/outputs/dex/velocast-server.jar" /data/local/tmp/velocast-server.jar >/dev/null
adb -s "$HOST_SERIAL" shell am start -W -S -n com.mastersoft.velocast.host/.debug.BenchmarkStimulusActivity >/dev/null 2>&1 || true

cleanup() {
  adb -s "$HOST_SERIAL" shell "pkill -f 'com.mastersoft.velocast.server.Main' >/dev/null 2>&1 || true" || true
  adb -s "$VIEWER_SERIAL" shell "run-as com.mastersoft.velocast rm -f files/bench_secret.hex >/dev/null 2>&1 || true" || true
}
trap cleanup EXIT

run_group() {
  local mode="$1"
  local codec="$2"
  local specs="$3"
  local run_id="bench-${mode}-${codec}-$(date +%s)"
  local secret
  secret="$(openssl rand -hex 32)"

  cleanup
  printf '%s\n' "$secret" | adb -s "$VIEWER_SERIAL" shell -T "run-as com.mastersoft.velocast sh -c 'mkdir -p files && cat > files/bench_secret.hex'"
  (printf '%s\n' "$secret" | adb -s "$HOST_SERIAL" shell -T "CLASSPATH=/data/local/tmp/velocast-server.jar app_process /system/bin com.mastersoft.velocast.server.Main --port $PORT --bind 0.0.0.0 --secret-from-stdin --bitrate-mode $mode --codec ${codec,,} --abr off > /data/local/tmp/velocast-bench-server.log 2>&1") &
  secret=""
  sleep 2

  local ext_dir="/sdcard/Android/data/com.mastersoft.velocast/files/bench/$run_id"
  adb -s "$VIEWER_SERIAL" shell rm -rf "$ext_dir"
  adb -s "$VIEWER_SERIAL" shell am start -W -S -n com.mastersoft.velocast/.debug.bench.BenchmarkActivity \
    --ez auto_start true --es host "$HOST_IP" --ei port "$PORT" --es run_id "$run_id" \
    --ei duration_sec "$DURATION_SEC" --es cells_spec "$specs" >/dev/null

  while ! adb -s "$VIEWER_SERIAL" shell "test -f '$ext_dir/done.json'" 2>/dev/null; do
    sleep 5
  done
  mkdir -p "$SCRIPT_DIR/results/raw/$run_id"
  adb -s "$VIEWER_SERIAL" pull "$ext_dir/summary.csv" "$SCRIPT_DIR/results/raw/$run_id/summary.csv"
  adb -s "$VIEWER_SERIAL" pull "$ext_dir/frames.csv" "$SCRIPT_DIR/results/raw/$run_id/frames.csv"
  cat "$SCRIPT_DIR/results/raw/$run_id/summary.csv"
}

run_group "CBR" "H264" "CBR:8000000:1.0:60:H264:${DURATION_SEC},CBR:4000000:1.0:60:H264:${DURATION_SEC},CBR:12000000:1.0:60:H264:${DURATION_SEC},CBR:16000000:1.0:60:H264:${DURATION_SEC},CBR:8000000:0.75:60:H264:${DURATION_SEC},CBR:6000000:0.75:30:H264:${DURATION_SEC},CBR:4000000:0.5:30:H264:${DURATION_SEC}"
run_group "VBR" "H264" "VBR:8000000:1.0:60:H264:${DURATION_SEC}"
run_group "CBR" "H265" "CBR:8000000:1.0:60:H265:${DURATION_SEC},CBR:6000000:1.0:60:H265:${DURATION_SEC}"
