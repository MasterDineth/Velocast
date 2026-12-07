# VeloCast Soak & Chaos Scripts (`tools/soak`)

Repeatable device-level stability, resource-leak, and thermal test scripts for Step S16.

## Prerequisites
- Authorised USB ADB connection (`adb devices -l`), or `-s <serial>`.
- `:server-core` running on the target phone (`com.mastersoft.velocast.server.Main`, either started by Host app / ADB or via `tools/spike/run-shell-server.sh`).
- JDK 17 on the host PC (for `VeloCastCycleClient.java`, which runs directly with zero external libraries).

## Scripts

| Script | Purpose | Default Parameters | Leak / Pass Criteria |
| --- | --- | --- | --- |
| `chaos-wifi-flap.sh` | Cycles Wi-Fi off/on (`svc wifi disable/enable`) | `--cycles 10 --down-seconds 5` | Wi-Fi recovers IP within 15 s; server PID stays alive; Wi-Fi restored on exit trap |
| `chaos-rotation-50.sh` | Rotates display `0 -> 1 -> 2 -> 3` 50 times | `--rotations 50 --delay-sec 0.75` | Server PID survives all rotations; rotation settings restored on exit trap |
| `soak-connect-disconnect-500.sh` | Runs 500 full AEAD handshake + `PING`/`PONG` + `BYE` cycles via `VeloCastCycleClient.java` | `--cycles 500` | `fd_delta <= 16`, `thread_delta <= 6`, `virtual_display_delta == 0`, `codec_delta == 0` |
| `soak-2hour-stream.sh` | Runs a 2-hour encrypted streaming soak with periodic memory & thermal logging | `--duration-seconds 7200 --interval-seconds 60` | Server alive for full 2 h; no unbounded `VmRSS` growth; `thermal_status < 3` |

## Examples

```bash
# 500 connect/disconnect cycles against an active server (secret passed via stdin, never argv)
echo "<64-char-hex-secret>" | ./tools/soak/soak-connect-disconnect-500.sh -s <serial>

# 50 display rotations while streaming
./tools/soak/chaos-rotation-50.sh -s <serial>

# 10 Wi-Fi flaps
./tools/soak/chaos-wifi-flap.sh -s <serial>

# 2-hour stream soak (or --monitor-only while a real Viewer phone streams)
echo "<64-char-hex-secret>" | ./tools/soak/soak-2hour-stream.sh -s <serial>
```
