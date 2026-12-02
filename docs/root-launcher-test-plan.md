# Root Launcher (`:launcher-root`) & Magisk Boot Recovery — Device Test Plan (`S10`)

Status: Unit-tested on JVM with fake persistent shell, fake clock + virtual sleep supervision tests, exact-argv `/proc/<pid>/cmdline` matching tests, golden Magisk script generation tests, and `:app-host` integration tests; real-device behaviour remains **Confirm on device** (`AGENTS.md` Rule 8).
Modules under test: `:server-core` (`LocalStatusSocketServer`, `ServerStatusLineFormatter`, `Main`), `:launcher-root` (`RootLauncher`, `LibsuPersistentRootShell`, `RootSupervisor`, `ProcessMatcher`, `MagiskBootScriptGenerator`, `LocalSocketRootServerStatusQuery`), `:app-host` (`DaemonController`, `PackageReplacedReceiver`, `RootBootScriptUpdater`, `ShizukuBootLauncherStarter`, `HostStatusRepository`, `HostMainActivity`).

---

## Security & Architecture Notes (`FUN-10`, `SEC-04`, `SEC-06`, `SEC-07`, `PERF-06`)

- **Optional & Advanced**: `RootLauncher.uiMetadata` exposes `isOptional = true`, `isAdvanced = true`, and `requiresSecurityWarning = true` so the Host UI displays the **Optional • Advanced** badge and warns that root mode runs capture and input injection as `uid 0`.
- **Root-only state directory**: `/data/adb/velocast` (`0700`) stores `server.pid`, `server.lock`, `server.log`, `process.log`, and `pairing_secret.hex` (each `0600`). No `/data/local/tmp` paths are used.
- **Stdin secret delivery**: `PAIRING_SECRET` is piped over stdin (`--secret-from-stdin`) via shell builtin `printf` or `< "$SECRET_FILE"` and never placed in `app_process` `argv` or logs.
- **Exact argv process matching**: `ProcessMatcher` parses `/proc/<pid>/cmdline` and requires exact `app_process*`, `/system/bin`, `com.mastersoft.velocast.server.Main`, and `--state-dir /data/adb/velocast` before sending `TERM`/`KILL`.
- **Zero polling / zero `su` status checks**: `LocalSocketRootServerStatusQuery` and `LocalSocketServerStatusClient` query `@velocast_server_status_<port>` (`LocalStatusSocketServer`) directly.

---

## Owner Device Checks (`Confirm on device`)

### Prerequisites
1. Rooted old phone with Magisk (or KernelSU/APatch supporting `/data/adb/service.d`) and `:app-host` debug APK installed (`./gradlew :app-host:installDebug`).
2. `PAIRING_SECRET` provisioned during `Prepare` (or via `PairingProvider`).
3. New phone running `:app-viewer` on the same Wi-Fi network.

---

### M-S10-01 — Optional/Advanced UI Labelling, Persistent `libsu` Shell & Directory Modes
- **Action**:
  1. Open `HostMainActivity` on the rooted old phone.
  2. Observe the **Optional • Advanced** badge and the `uid 0` security warning banner.
  3. Tap **Grant Root**, approve once in Magisk, then tap **Start Server**.
  4. Inspect `/data/adb/velocast` and `/proc/<pid>/cmdline` via `adb shell su -c "..."`.
- **Expected**:
  - Magisk logs a single root shell grant for `com.mastersoft.velocast.host` (no repeated 2-second `su` toasts or log entries while `HostMainActivity` remains open).
  - `/data/adb/velocast` has mode `0700`; `server.pid`, `server.lock`, `server.log`, `process.log` have mode `0600`.
  - `/proc/<pid>/cmdline` contains `--secret-from-stdin` and never contains the pairing secret.
  - Status pill updates to `RUNNING` via `@velocast_server_status_<port>` without `/proc` scans.

### M-S10-02 — `flock` Single-Instance, Exact-Argv Stop & Supervision Back-Off / Crash Loop
- **Setup**: Server started via `RootLauncher` in `HostMainActivity`.
- **Action**:
  1. Attempt a second `flock -n 9` launch against `/data/adb/velocast/server.lock` while the server is running and confirm it exits cleanly without starting a duplicate instance.
  2. Kill the `app_process` PID (`su -c "kill -9 <pid>"`) while `HostMainActivity` is running and observe the supervisor status line.
  3. Repeat killing the server within 5 minutes until `maxFailuresInWindow` (5) is reached, or temporarily break the port (e.g. bind conflict) to trigger 5 failures.
  4. Restart cleanly via **Start Server** and tap **Stop Server**.
- **Expected**:
  - On single crash, `RootSupervisor` transitions through `BackingOff` (1 s, 2 s, 4 s, ... capped at 60 s) and restarts the server automatically; the viewer reconnects.
  - On 5 failures within 5 minutes, supervision halts in `StoppedAfterCrashLoop` and displays the failure count/window reason in `txtRootSupervisorStatus`.
  - Tapping **Stop Server** verifies exact `/proc/<pid>/cmdline` argv and terminates only the verified server process.

### M-S10-03 — Magisk `service.d` One-Shot Boot Auto-Start & App Update Regeneration
- **Setup**: Enable **Auto-Start on Boot (Magisk)** in `HostMainActivity`, verify `/data/adb/service.d/velocast.sh` exists (`0700`) and `/data/adb/velocast/pairing_secret.hex` exists (`0600`).
- **Action**:
  1. Reboot the old phone and wait for Wi-Fi without touching the old phone or opening `HostMainActivity`.
  2. Connect from `:app-viewer` using the stored pairing secret.
  3. Open `HostMainActivity` and verify status shows `RUNNING` (and `BootRecoveryCoordinator` sees the already-running root server via local socket without spawning `su`).
  4. Reinstall/upgrade `:app-host` (`adb install -r ...`) to trigger `MY_PACKAGE_REPLACED` and check the timestamp/contents of `/data/adb/service.d/velocast.sh`.
- **Expected**:
  - After reboot, `velocast.sh` waits boundedly for `sys.boot_completed=1` and a global IPv4 address, resolves the APK path via `pm path`, starts the server once with `setsid` + `flock`, and exits (`0`).
  - Viewer connects and streams without any manual input on the old phone.
  - On app update (`MY_PACKAGE_REPLACED`), `PackageReplacedReceiver` regenerates `/data/adb/service.d/velocast.sh` cleanly while preserving dynamic `pm path` resolution.
