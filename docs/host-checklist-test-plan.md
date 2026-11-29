# Host App ChecklistEngine, Status StateFlow & Regression Alerts — Manual Device Test Plan (`S08A`)

Status: Ready for owner verification on a real Android old phone (`AGENTS.md` Rule 8 — **Confirm on device**).
Module under test: `:app-host` (`ChecklistEngine`, `AndroidSettingsReader`, `AndroidGuideIntentFactory`, `HostStatusRepository`, `SharedPreferencesHostStatusStore`, `LocalSocketServerStatusClient`, `BinderServerStatusClient`, `AndroidRegressionNotifier`, `HostMainActivity`, `DaemonController`).

## Prerequisites

1. **Old phone**: Android 11–16+ (`API 30–36+`) with `:app-host` debug APK installed (`./gradlew :app-host:installDebug`).
2. **ADB connection from computer or Viewer**: Needed only for `M-S08A-02` (`pm grant com.mastersoft.velocast.host android.permission.WRITE_SECURE_SETTINGS`).

---

## Test Cases

### M-S08A-01 — Instant status hydration & zero `su` polling (`PERF-06`)
- **Setup**: Install `:app-host`, open `HostMainActivity` once so `SharedPreferencesHostStatusStore` saves an initial `HostStatus`, then force-stop or swipe away `:app-host` from Recents.
- **Action**:
  1. Re-open `HostMainActivity` and observe the UI immediately on launch.
  2. Leave `HostMainActivity` open in the foreground for 30 seconds while monitoring `logcat` and Magisk / root manager logs (if rooted).
- **Expected**:
  - The endpoint/status renders immediately from persisted `HostStatus` without waiting for a shell round-trip.
  - Zero `su` prompts, zero Magisk toast/log entries every 2 seconds, and zero `/proc` scans occur while `HostMainActivity` stays open (`DaemonController.isRunning` queries `LocalSocketServerStatusClient` only).

### M-S08A-02 — Direct `Settings.Global` fixes with `WRITE_SECURE_SETTINGS` (`RQ-10`)
- **Setup**:
  - Grant `WRITE_SECURE_SETTINGS` via ADB: `adb shell pm grant com.mastersoft.velocast.host android.permission.WRITE_SECURE_SETTINGS`.
  - Disable **Stay awake**, turn **Wireless debugging** OFF, and set `adb_allowed_connection_time` to `604800000` (`adb shell settings put global adb_allowed_connection_time 604800000`).
- **Action**:
  1. Trigger `ChecklistEngine.evaluateAll()` / `HostStatusRepository.refresh()` and inspect states for `WIRELESS_DEBUGGING`, `NO_AUTH_TIMEOUT`, and `STAY_AWAKE_WHILE_CHARGING`.
  2. Call `HostStatusRepository.fixItem(...)` for each of those three items.
  3. Repeat on an OEM ROM (e.g. Xiaomi HyperOS / Samsung One UI) with any OEM security restriction enabled to confirm `fix()` re-checks and reports `FixResult.Failed` rather than faking success if the platform blocks the write.
- **Expected**:
  - Before fix: all three items report `ItemState.NeedsAction`.
  - After fix on AOSP / permitted ROM: each returns `FixResult.Fixed` and re-check confirms `ItemState.Done` (`adb_wifi_enabled == 1`, `adb_allowed_connection_time == 0`, `stay_on_while_plugged_in != 0`).
  - Confirm on device whether OEM ROMs allow `adb_wifi_enabled = 1` via `WRITE_SECURE_SETTINGS` when Wi-Fi is connected.

### M-S08A-03 — Guide `Intent` fallback when `WRITE_SECURE_SETTINGS` is not granted
- **Setup**: Revoke `WRITE_SECURE_SETTINGS` (`adb shell pm revoke com.mastersoft.velocast.host android.permission.WRITE_SECURE_SETTINGS`), disable battery optimisation exemption, and disable notifications for `:app-host`.
- **Action**:
  1. Call `fixItem` / `guideFor` for `DEV_OPTIONS_ENABLED`, `WIRELESS_DEBUGGING`, `BATTERY_OPTIMISATION_OFF`, `NOTIFICATIONS_ALLOWED`, `BOOT_RECEIVER_READY`, and `WIFI_CONNECTED`.
  2. Launch the returned `Intent` on the test phone.
- **Expected**:
  - `fixItem` returns `FixResult.NeedsUserAction` with a non-null `guideIntent` (no write attempted).
  - Each `Intent` opens the corresponding Android Settings screen (`About phone`, `Developer options`, `Battery optimization`, `App notifications`, `App info`, `Wi-Fi`) without throwing `ActivityNotFoundException` across target OEMs *(Confirm on device)*.

### M-S08A-04 — High-importance regression notification (`RQ-05`, `S08`)
- **Setup**: Ensure `POST_NOTIFICATIONS` is granted to `:app-host`, all required checklist items are `Done`, and `HostStatusRepository.refresh()` records `HostReadiness.READY`.
- **Action**:
  1. Switch **Wireless debugging** OFF in Developer options (or toggle Wi-Fi OFF).
  2. Trigger `HostStatusRepository.refresh()`.
  3. Trigger `HostStatusRepository.refresh()` a second time without fixing the item.
  4. Re-enable **Wireless debugging** (and Wi-Fi) and trigger `HostStatusRepository.refresh()`.
- **Expected**:
  - Step 2: `HostStatus.regressedItems` contains `WIRELESS_DEBUGGING`, `readiness` becomes `NEEDS_ATTENTION`, and a **high-importance** heads-up notification (`notif_regression_title` on channel `velocast_host_regression`) appears. Tapping it opens `HostMainActivity`.
  - Step 3: No duplicate alert sound/heads-up is fired for the already-known regression.
  - Step 4: `regressedItems` clears, `readiness` returns to `READY`, and the notification is automatically cancelled.

### M-S08A-05 — Battery, charging, Wi-Fi IP, and optional launcher detection
- **Setup**: Connect the old phone to Wi-Fi (including an offline LAN Wi-Fi without Internet access) and plug/unplug a charger.
- **Action**: Refresh `HostStatusRepository` while plugged in and unplugged, and on a device with Shizuku or Magisk/KernelSU installed vs stock unrooted.
- **Expected**:
  - `WIFI_CONNECTED` is `Done` on offline LAN Wi-Fi (`TRANSPORT_WIFI`, without requiring `NET_CAPABILITY_INTERNET`) and `address` shows the IPv4 Wi-Fi address.
  - `CHARGING_STATE` transitions `Optional` (unplugged) <-> `Done` (plugged in) without marking overall `readiness` as `NEEDS_ATTENTION`, and `batteryPercent` / `isCharging` match the system battery indicator.
  - `OPTIONAL_LAUNCHER_AVAILABLE` reports `Done` when Shizuku or root paths are present and `Optional` otherwise, without spawning `su`.
