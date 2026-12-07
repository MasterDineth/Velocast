# VeloCast Benchmark Harness (`tools/bench`)

Runs automated or interactive multi-cell streaming benchmarks across rate-control mode (`CBR`/`VBR`),
bitrate, resolution scale, FPS, and codec (`H264`/`H265`) for 60 s per cell (configurable).

## Metrics Recorded
- **Per frame (`frames.csv`)**: `seq`, `pts_us`, `capture_us`, `queue_us`, `decode_us`, `render_us`,
  `net_us` (clock-synced capture-to-receive), `e2e_us` (clock-synced capture-to-render), `queue_depth`,
  `drops_total`, `is_keyframe`, `battery_temp_c`, `thermal_status` (`PowerManager`).
- **Per cell (`summary.csv` / Markdown table)**: achieved FPS, throughput Mbps, median & p95 stage
  times, p99 e2e, max queue depth, drops, skipped non-keyframes, periodic keyframe request recovery
  latency (`median` and `max`), battery temperature start/end/peak °C, `PowerManager` thermal status,
  ART GC delta, blocking GC count delta, and allocated bytes per frame.

## Usage (PowerShell on Windows)
```powershell
.\tools\bench\run-bench.ps1 -HostSerial <OLD_PHONE_SERIAL> -ViewerSerial <NEW_PHONE_SERIAL> -DurationSec 60
```

## Usage (Bash on macOS/Linux)
```bash
./tools/bench/run-bench.sh --host <OLD_PHONE_SERIAL> --viewer <NEW_PHONE_SERIAL> --duration 60
```

## Security Notes
- A fresh 32-byte random session secret is generated per server group and streamed over `stdin` to
  the host server (`--secret-from-stdin`) and to the viewer's app-private `files/bench_secret.hex`
  via `run-as`. `BenchmarkActivity` reads, zeroizes, and deletes the file before connecting.
- Secrets are never passed via `Intent` extras, command-line arguments, or log output.

## Output Location & Transport Notes
- The viewer writes per-group `summary.csv`, `frames.csv`, `gc.json`, and `done.json` to
  `getExternalFilesDir("bench")` (falling back to app-private `files/bench` if shared storage is
  unavailable).
- `run-bench.ps1` and `run-bench.sh` auto-detect the phone's `wlan0` Wi-Fi IPv4 address (before
  VPN `tun*` / cellular `rmnet*` interfaces) so traffic runs directly over LAN Wi-Fi.
