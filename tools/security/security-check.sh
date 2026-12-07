#!/usr/bin/env bash
set -euo pipefail

export MSYS_NO_PATHCONV=1
export MSYS2_ARG_CONV_EXCL="*"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"

HOST="127.0.0.1"
PORT="27183"
MODE="all"
SCAN_START="27170"
SCAN_END="27200"
SERIAL="${ADB_SERIAL:-}"
RUN_GRADLE=false

while [[ $# -gt 0 ]]; do
  case "$1" in
    --host) HOST="$2"; shift 2 ;;
    --port) PORT="$2"; shift 2 ;;
    --mode) MODE="$2"; shift 2 ;;
    --scan-start) SCAN_START="$2"; shift 2 ;;
    --scan-end) SCAN_END="$2"; shift 2 ;;
    -s|--serial) SERIAL="$2"; shift 2 ;;
    --run-gradle) RUN_GRADLE=true; shift ;;
    -h|--help)
      echo "Usage: $0 [--host IP] [--port PORT] [--mode all|unauth|malformed|portscan] [--scan-start N] [--scan-end N] [-s SERIAL] [--run-gradle]"
      exit 0
      ;;
    *)
      echo "Unknown option: $1" >&2
      exit 1
      ;;
  esac
done

if [[ "$RUN_GRADLE" == "true" ]]; then
  echo "==> Running Gradle protocol & security test suites..."
  cd "$REPO_ROOT"
  ./gradlew :protocol:test :integration-tests:testDebugUnitTest --tests "*SecuritySuiteTest*" --console=plain
fi

if [[ -n "$HOST" ]]; then
  PY_ARGS=(--host "$HOST" --port "$PORT" --mode "$MODE" --scan-start "$SCAN_START" --scan-end "$SCAN_END")
  if [[ -n "$SERIAL" ]]; then
    PY_ARGS+=(--serial "$SERIAL")
  fi
  python3 "${SCRIPT_DIR}/security_probe.py" "${PY_ARGS[@]}"
fi
