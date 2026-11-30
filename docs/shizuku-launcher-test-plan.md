# Shizuku Launcher (`:launcher-shizuku`) & Hands-Free Post-Boot Launch — Device Test Plan (`S09`)

Status: Unit-tested on JVM with fake Shizuku facade, `ServerRunner` Context-free runtime test, mDNS discovery record tests, and `:app-host` boot integration tests; real-device behaviour remains **Confirm on device** (`AGENTS.md` Rule 8).
Modules under test: `:protocol` (`VeloCastDiscoveryRecord`), `:server-core` (`ServerLauncher`, `ServerRunner`), `:launcher-shizuku` (`ShizukuLauncher`, `ServerUserService`, `ServerUserServiceRuntime`, `AndroidShizukuFacade`, `AndroidNsdServiceAdvertiser`), `:client-core` (`VeloCastMdnsDiscovery`, `HostEndpointResolver`, `HostDirectServerLauncher`), `:app-host` (`ShizukuBootLauncherStarter`, `BootRecoveryCoordinator`, `HostStatusRepository`, `HostMainActivity`).

---

## Platform Notes (`L5`, `RQ-17`)

- **Standard Shizuku (non-rooted)**: Must be started via Wireless debugging after each reboot. Until started, `ShizukuLauncher` reports `ShizukuState.NotRunning` with the exact next action (*Open Shizuku and start it via Wireless debugging*) and **never blocks** the primary ADB Wi-Fi or USB OTG routes.
- **Start-on-boot community forks**: Forks of Shizuku that implement start-on-boot require **Wi-Fi connectivity** (`L2`, `L5`) and, on devices with a secure lock screen, may wait until **first unlock** (`L10`) before Wireless debugging and the Shizuku binder come up. `BootRecoveryCoordinator` and `ShizukuBootLauncherStarter` wait for the Shizuku binder with capped exponential back-off (`1 s -> 2 s -> 4 s -> ... -> 15 s`, up to `120 s`), then start `ServerUserService` and advertise `_velocast._tcp` automatically.
- **Secret isolation**: `PAIRING_SECRET` is provisioned once during `Prepare` (`PairingProvider` -> `HostSecretStore` in `AndroidKeyStore`) and passed strictly via the `IServerUserService.startServer(...)` Binder transaction in memory—never via command-line `argv`.

---

## Owner Device Checks (`Confirm on device`)

### Prerequisites
1. Old phone running Android 11–16 (`API 30–36`) with `:app-host` debug APK installed (`./gradlew :app-host:installDebug`).
2. `PAIRING_SECRET` provisioned during `Prepare` (or via `PairingProvider` test flow).
3. New phone running `:app-viewer` on the same 5 GHz Wi-Fi network.

---

### M-S09-01 — Shizuku Detection & Guidance Across All 4 States (`NotInstalled`, `NotRunning`, `PermissionNeeded`, `Ready`)
- **Action**:
  1. Ensure Shizuku is **not installed** and open `HostMainActivity`. Check the **Optional Shizuku Launcher** card and verify ADB readiness is still `READY`.
  2. Tap **Install Shizuku** and confirm it opens the download page; tap **Shizuku & Boot Guide** and confirm the in-app dialog explains standard Shizuku vs start-on-boot forks and opens setup/download links.
  3. Install Shizuku (`moe.shizuku.privileged.api`) without starting its service; reopen `HostMainActivity`.
  4. Start Shizuku via Wireless debugging, return to `HostMainActivity`, and tap **Grant Permission**; approve once in the Shizuku dialog, then deny/revoke once in Shizuku Manager and re-check.
- **Expected**:
  - `NotInstalled` -> shows `Not installed`, next action `Install Shizuku`, ADB route unaffected.
  - `NotRunning` -> shows `Installed, not running`, button `Open Shizuku` launches Shizuku.
  - `PermissionNeeded` -> shows `Permission needed`, button `Grant Permission` opens the Shizuku permission prompt.
  - `Ready` -> shows `Ready (uid shell)`, button becomes `Start via Shizuku`.

### M-S09-02 — `ServerUserService` Launch as `uid 2000`, `PAIRING_SECRET` Auth & Clean `destroy()`
- **Setup**: Shizuku running and authorized (`ShizukuState.Ready`), pairing secret stored in `HostSecretStore`.
- **Action**:
  1. Tap **Start via Shizuku** in `HostMainActivity`.
  2. Verify via `adb shell ps -A -o UID,PID,NAME | grep velocast` that `:velocast_server` runs as `uid 2000` (`shell`), and check `/proc/<pid>/cmdline` and `logcat` to confirm no secret appears in argv or logs.
  3. Connect from a viewer (or protocol-v2 client) using the stored `PAIRING_SECRET` and verify display capture + touch injection work.
  4. Tap **Stop Shizuku** in `HostMainActivity` (or stop Shizuku Manager to simulate binder death).
- **Expected**:
  - Card shows `Running via Shizuku on port <port> • Advertising _velocast._tcp`.
  - `ServerUserService.destroy()` closes `ServerRunner`, releases the port, and exits the UserService process cleanly.
  - Stopping Shizuku Manager triggers `binderDead`, stops `_velocast._tcp` advertisement, clears active state, and transitions cleanly back to `NotRunning` without crashing.

### M-S09-03 — `_velocast._tcp` mDNS Advertisement & Viewer Preference Over Stored IP
- **Setup**: Start the server via Shizuku on the old phone (e.g., on DHCP IP A, port `27183`). Record the advertised TXT attributes (`id`, `pv=2`, `m=shizuku`) using an mDNS browser or `avahi-browse -r _velocast._tcp`.
- **Action**:
  1. Save a stale/incorrect `lastAddress` in the viewer's `DeviceStore` for that `deviceId` (e.g., `192.168.1.250`).
  2. Connect using `HostDirectServerLauncher` / `HostEndpointResolver`.
  3. Switch the server port or DHCP IP and reconnect without running ADB.
- **Expected**:
  - Viewer resolves `_velocast._tcp` matching `deviceId`, **prefers the discovered IP/port over the stale stored IP**, completes the `PAIRING_SECRET` handshake, and streams with no ADB step.
  - When `_velocast._tcp` is stopped/unavailable, `HostEndpointResolver` falls back to the stored IP after timeout.

### M-S09-04 — Post-Reboot Binder Wait & Hands-Free Auto-Start (`RQ-17`, `L5`, `L10`)
- **Setup**: Configure `HostLaunchMethod.SHIZUKU` in `:app-host` (tap **Start via Shizuku** once so `BootStatusStore` records `SHIZUKU`), install a start-on-boot Shizuku fork (or Sui) on the old phone, and ensure Wi-Fi auto-connects.
- **Action**:
  1. Reboot the old phone (test first with **None/Swipe** lock, then repeat with a **PIN/Pattern** lock).
  2. Do not touch the phone for 2 minutes after boot.
  3. Inspect `BootStatus` summary in `HostMainActivity` (or `/data/user_de/0/com.mastersoft.velocast.host/shared_prefs/velocast_host_boot_status.xml`) and connect from the viewer without touching the old phone.
- **Expected**:
  - `BootRecoveryCoordinator` defers while locked (`DEFERRED_UNTIL_UNLOCK`), then after unlock `ShizukuBootLauncherStarter` waits for the Shizuku binder with back-off, starts `ServerUserService`, advertises `_velocast._tcp`, and records `LauncherBootResult.STARTED` in `BootStatus`.
  - With standard non-auto-starting Shizuku, `ShizukuBootLauncherStarter` times out cleanly after the bounded window (`LauncherBootResult.FAILED`), surfaces the exact reason in `BootStatus`, and leaves ADB routes working.

---

## Results Log (fill in after device testing)

| Check ID | Device / Android Version / ROM | Shizuku Variant | Result (`PASS`/`FAIL`) | Notes / Observed Behaviour |
| --- | --- | --- | --- | --- |
| `M-S09-01` | | | | |
| `M-S09-02` | | | | |
| `M-S09-03` | | | | |
| `M-S09-04` | | | | |
