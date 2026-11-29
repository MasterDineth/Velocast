# Host App KeepAliveService, BootReceiver & PairingProvider — Device Verification & Test Plan (`S08B`)

Status: Partially verified on `M2101K6G` (`6f8d1516`, Android 16 / API 36); reboot, secure lock-screen (`L10`), physical unplug, and 1-hour soak tests remain **Confirm on device** (`AGENTS.md` Rule 8).
Module under test: `:app-host` (`KeepAliveService`, `KeepAliveController`, `KeepAliveMetricsRecorder`, `BootReceiver`, `BootRecoveryJobService`, `BootRecoveryCoordinator`, `SharedPreferencesBootStatusStore`, `PairingProvider`, `PairingCallHandler`, `PairingWindowController`).

---

## Observed Device Results (`M2101K6G` / `6f8d1516`, Android 16, `targetSdk 36`)

### 1. `PairingProvider` over ADB (`uid 2000`)
Executed against installed `:app-host` debug build (`com.mastersoft.velocast.host`):
1. Initial state: `no_backup/velocast_host_secrets` absent (`No such file or directory`).
2. First call (no secret stored yet):
   ```sh
   adb -s 6f8d1516 shell content call --uri content://com.mastersoft.velocast.host.pairing --method setPairing --extra secret:s:<32-byte-base64>
   ```
   - Output: `Result: Bundle[{status=stored, ok=true}]`
   - Verified file permissions via `run-as`: `-rw------- 1 u0_a353 u0_a353 81 ... pairing_secret.vck` inside `drwx------ ... no_backup/velocast_host_secrets`.
   - `logcat -s PairingProvider`: `Accepted and stored pairing secret from uid=2000` (no secret material logged).
3. Immediate second call while pairing window is closed:
   - Threw `java.lang.SecurityException: Pairing window is closed and a pairing secret is already stored.`
   - `logcat -s PairingProvider`: `Rejected pairing call reason=PAIRING_WINDOW_CLOSED uid=2000: Pairing window is closed and a pairing secret is already stored.`
4. Cleanup: removed temporary `no_backup/velocast_host_secrets` directory after check.

### 2. `KeepAliveService` Foreground Type, Lock Lifecycle, Unplug Release & Short-Window Telemetry
1. **Android 14–16 FGS restriction verified**: Calling `am start-foreground-service` directly while `:app-host` was in `CEM` (cached empty, no foreground Activity, and not exempt from battery optimisations) threw `ForegroundServiceStartNotAllowedException`. Starting `KeepAliveService` from `HostMainActivity.onResume()` (`ACTIVITY_STARTER`) or `BootReceiver` (`ACTION_BOOT_COMPLETED`, `REASON_BOOT_COMPLETED`) is allowed.
2. **Active foreground service & locks while charging** (backgrounded via `KEYCODE_HOME`):
   - `dumpsys activity services com.mastersoft.velocast.host`: `isForeground=true foregroundId=1002 types=0x00000010` (`FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE`).
   - `dumpsys power`: `PARTIAL_WAKE_LOCK 'VeloCast:HostKeepAliveWake' ACQ=-1m21s525ms LONG (uid=10353 isFrozen=false pid=15215)`.
   - `dumpsys wifi`: `WifiLock{VeloCast:HostKeepAliveWifi type=4 uid=1000 workSource=WorkSource{10353 com.mastersoft.velocast.host}}` (`lockMode=4 = WIFI_MODE_FULL_LOW_LATENCY`).
3. **Observed battery & thermal readings (~81.5 s continuous hold on AC charge)**:
   - Baseline (`t=0`): `AC powered: true`, `level: 90%`, `voltage: 4321 mV`, `temperature: 33.4 °C`, `Thermal Status: 0`, HAL battery sensor `33.5 °C` / `33.4 °C`.
   - End of ~81.5 s hold (`ACQ=-1m21s525ms`): `AC powered: true`, `level: 90%`, `voltage: 4321 mV`, `temperature: 33.5 °C` (`+0.1 °C`), `Thermal Status: 0` (no throttling), HAL battery sensor `33.5 °C`.
   - Note: A full **1-hour** on-charge soak (`M-S08B-04`) is still required to satisfy the 1-hour thermal/battery acceptance criterion.
4. **Simulated unplug (`dumpsys battery unplug` + 2 s wait, then `dumpsys battery reset`)**:
   - After `dumpsys battery unplug`: both `VeloCast:HostKeepAliveWake` and `VeloCast:HostKeepAliveWifi` were immediately released (`NO_WAKELOCK`, `NO_WIFILOCK`).
   - After `dumpsys battery reset`: `AC powered: true`, `level: 90%`, `status: 4` restored cleanly.

---

## Owner Device Checks (`Confirm on device`)

### Prerequisites
1. Old phone running Android 11–16+ (`API 30–36+`) with `:app-host` debug APK installed (`./gradlew :app-host:installDebug`).
2. `WRITE_SECURE_SETTINGS` granted once via ADB:
   ```sh
   adb shell pm grant com.mastersoft.velocast.host android.permission.WRITE_SECURE_SETTINGS
   ```
3. Phone joined to a saved Wi-Fi network; battery optimisation exemption recommended (`cmd deviceidle whitelist +com.mastersoft.velocast.host`).

---

### M-S08B-01 — Post-reboot Wireless Debugging Recovery Without Screen Lock (`R3`, `L2`, `L4`)
- **Setup**: Set screen lock to **None** or **Swipe**. Confirm `WRITE_SECURE_SETTINGS` is granted. Switch Wireless debugging ON, verify `HostMainActivity` shows `HostLaunchMethod.ADB_WIFI` (or configured launcher), then turn off/reboot the phone while connected to Wi-Fi.
- **Action**:
  1. Wait up to 60 seconds after the home screen appears without touching the phone.
  2. Inspect `adb shell settings get global adb_enabled`, `adb shell settings get global adb_wifi_enabled`, and `BootStatus` (`run-as com.mastersoft.velocast.host cat /data/user_de/0/com.mastersoft.velocast.host/shared_prefs/velocast_host_boot_status.xml`).
  3. Attempt to connect from the Viewer over Wi-Fi without touching the old phone.
- **Expected**:
  - `adb_enabled == 1` and `adb_wifi_enabled == 1` return automatically once Wi-Fi connects (`L2`, `L4`).
  - `BootStatus` records `phase=SUCCEEDED`, `wireless_restored=true`, non-null `recovery_duration_ms`, and timestamped attempts in `attempts_log`.
  - If Wi-Fi was off or `WRITE_SECURE_SETTINGS` was revoked, `BootStatus` records `phase=FAILED` with `WIFI_NOT_CONNECTED_TIMEOUT` (after 10 minutes) or `MISSING_WRITE_SECURE_SETTINGS` (immediate).

### M-S08B-02 — Direct Boot (`LOCKED_BOOT_COMPLETED`) With Secure PIN/Pattern Lock (`R4`, `L10`)
- **Setup**: Enable a secure **PIN** or **Pattern** lock on the old phone. Ensure `WRITE_SECURE_SETTINGS` is granted and Wi-Fi auto-connects.
- **Action**:
  1. Reboot the old phone and **do NOT unlock it** for 2 minutes.
  2. Observe `logcat -s BootReceiver BootRecoveryJobService` (via USB cable) and `BootStatus` in Device Encrypted storage (`/data/user_de/0/com.mastersoft.velocast.host/shared_prefs/velocast_host_boot_status.xml`). Record whether `adb_wifi_enabled` comes back before first unlock on this Android version/OEM.
  3. Unlock the phone once (`BOOT_COMPLETED` fires) and re-inspect `logcat` and `BootStatus`.
- **Expected**:
  - `BootReceiver` receives `LOCKED_BOOT_COMPLETED` without crashing on Credential Encrypted (`CE`) storage (`HostSecretStore` / `noBackupFilesDir` are never accessed while locked).
  - If `BootStatus` shows `user_unlocked=false` before unlock, configured launchers (`Shizuku` / `Root`) and `KeepAliveService` defer cleanly (`DEFERRED_UNTIL_UNLOCK`) until `BOOT_COMPLETED` fires after first unlock.
  - Record exact device/ROM behaviour (whether Wireless debugging came back before unlock or waited for first unlock) in the PR / test results.

### M-S08B-03 — Physical Charger Unplug & Replug Lifecycle (Idle vs Active Session)
- **Setup**: Plug the old phone into an AC/USB charger and open `HostMainActivity` so `KeepAliveService` starts (`connectedDevice`).
- **Action**:
  1. With no active mirroring session, physically unplug the charger and wait 5 seconds. Check `dumpsys power | grep VeloCast` and `dumpsys wifi | grep VeloCast`, and check the notification text.
  2. Replug the charger and check both dumpsys outputs again.
  3. Start an active mirroring session (`KeepAliveService.ACTION_SESSION_STATE` with `EXTRA_SESSION_ACTIVE=true`), unplug the charger, and verify locks remain held until the session ends.
- **Expected**:
  - Unplugged + idle: both `VeloCast:HostKeepAliveWake` and `VeloCast:HostKeepAliveWifi` are released immediately, and notification switches to standing-by copy.
  - Charging OR active session: both locks are held (`WIFI_MODE_FULL_LOW_LATENCY` + bounded `PARTIAL_WAKE_LOCK`).

### M-S08B-04 — One-Hour On-Charge `KeepAliveService` Soak (`S08` Acceptance Criterion)
- **Setup**: Connect the old phone to a standard charger at ambient room temperature (~80–90% battery or lower so charging progress is observable). Start `KeepAliveService` and background the Host app.
- **Action**:
  1. Record `dumpsys battery` (`level`, `voltage`, `temperature`) and `dumpsys thermalservice` (`Thermal Status`) at `t = 0 min`.
  2. Leave `KeepAliveService` running on charge for **60 minutes** (`1 hour`).
  3. Record `dumpsys battery` and `dumpsys thermalservice` at `t = 15, 30, 45, 60 min`, and confirm `HostAppServices.keepAliveMetricsRecorder.summarize()` reports `throttledSampleCount == 0`.
- **Expected**:
  - Zero thermal throttling (`Thermal Status < THERMAL_STATUS_MODERATE`, expected `0` / `1`).
  - Battery level increases or stays at 100% on charge (no net battery drain beyond charging).

### M-S08B-05 — `PairingProvider` Caller & Pairing Window Enforcement
- **Setup**: Ensure `:app-host` is installed and unlocked. Clear `no_backup/velocast_host_secrets` if testing first-time provisioning.
- **Action**:
  1. From ADB (`uid 2000`), run:
     `adb shell content call --uri content://com.mastersoft.velocast.host.pairing --method setPairing --extra secret:s:<base64-32-bytes>`
  2. Immediately repeat step 1 while no pairing window is open.
  3. Attempt to invoke `content://com.mastersoft.velocast.host.pairing` from an unprivileged app (`uid >= 10000`) or invoke `content query --uri content://com.mastersoft.velocast.host.pairing`.
- **Expected**:
  - Step 1 succeeds (`Bundle[{ok=true, status=stored}]`) and persists `pairing_secret.vck` encrypted via `AndroidKeyStore`.
  - Step 2 fails with `SecurityException` (`PAIRING_WINDOW_CLOSED`) and logs warning without exposing the secret.
  - Step 3 fails with `SecurityException` (`UNAUTHORIZED_UID` / `UNSUPPORTED_METHOD`).
