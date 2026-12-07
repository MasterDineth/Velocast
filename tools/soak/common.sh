#!/usr/bin/env bash
# Shared ADB and resource-snapshot helpers for VeloCast soak and chaos scripts.

export MSYS_NO_PATHCONV=1
export MSYS2_ARG_CONV_EXCL="*"

resolve_adb_args() {
  local serial="${1:-${ADB_SERIAL:-}}"
  if [[ -n "$serial" ]]; then
    ADB_ARGS=(-s "$serial")
    return 0
  fi
  local devices=()
  while IFS= read -r line; do
    if [[ "$line" =~ ^([^[:space:]]+)[[:space:]]+device([[:space:]]|$) ]]; then
      devices+=("${BASH_REMATCH[1]}")
    fi
  done < <(adb devices)

  if [[ ${#devices[@]} -eq 0 ]]; then
    echo "No authorised ADB device detected. Check 'adb devices -l'." >&2
    return 1
  elif [[ ${#devices[@]} -gt 1 ]]; then
    echo "Multiple ADB devices detected; pass -s <serial>:" >&2
    adb devices -l >&2
    return 1
  fi
  ADB_ARGS=(-s "${devices[0]}")
}

find_server_pid() {
  adb "${ADB_ARGS[@]}" shell '
    for d in /proc/[0-9]*; do
      pid="${d##*/}"
      if [ -r "$d/cmdline" ]; then
        cmd=$(tr "\0" " " < "$d/cmdline" 2>/dev/null || true)
        case "$cmd" in
          *com.mastersoft.velocast.server.Main*)
            echo "$pid"
            exit 0
            ;;
        esac
      fi
    done
  ' | tr -d '\r\n '
}

collect_resource_snapshot() {
  local pid="$1"
  local fd_count="-1"
  local threads="-1"
  local vm_rss_kb="-1"
  local alive="0"

  if [[ -n "$pid" ]]; then
    local proc_stats
    proc_stats=$(adb "${ADB_ARGS[@]}" shell "
      if [ -d '/proc/$pid' ]; then
        alive=1
        fds=\$(ls -1 '/proc/$pid/fd' 2>/dev/null | wc -l | tr -d ' ')
        threads=\$(awk '/^Threads:/{print \$2}' '/proc/$pid/status' 2>/dev/null | tr -d ' ')
        rss=\$(awk '/^VmRSS:/{print \$2}' '/proc/$pid/status' 2>/dev/null | tr -d ' ')
        echo \"\$alive \${fds:--1} \${threads:--1} \${rss:--1}\"
      else
        echo '0 -1 -1 -1'
      fi
    " | tr -d '\r')
    read -r alive fd_count threads vm_rss_kb <<< "$proc_stats"
  fi

  local vd_count
  vd_count=$(adb "${ADB_ARGS[@]}" shell "dumpsys display 2>/dev/null | grep -cE 'VeloCast|VirtualDisplay'" | tr -d '\r\n ' || echo "0")
  [[ -z "$vd_count" ]] && vd_count="0"

  local codec_count
  codec_count=$(adb "${ADB_ARGS[@]}" shell "dumpsys media.codec 2>/dev/null | grep -cE 'c2\.|OMX\.'" | tr -d '\r\n ' || echo "0")
  [[ -z "$codec_count" ]] && codec_count="0"

  local batt_info
  batt_info=$(adb "${ADB_ARGS[@]}" shell "dumpsys battery 2>/dev/null | awk '/level:/{lvl=\$2} /temperature:/{temp=\$2} END{printf \"%s %.1f\", (lvl?lvl:-1), (temp?temp/10.0:-1.0)}'" | tr -d '\r')
  local battery_pct="-1"
  local battery_temp_c="-1.0"
  read -r battery_pct battery_temp_c <<< "$batt_info"

  local thermal_status
  thermal_status=$(adb "${ADB_ARGS[@]}" shell "dumpsys thermalservice 2>/dev/null | awk -F': ' '/Current Thermal Status:/{print \$2; exit}'" | tr -d '\r\n ')
  [[ -z "$thermal_status" ]] && thermal_status="-1"

  echo "${alive},${fd_count},${threads},${vm_rss_kb},${vd_count},${codec_count},${battery_pct},${battery_temp_c},${thermal_status}"
}
