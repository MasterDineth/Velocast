# Rescue Session Features — Device Test Plan (`S11A`)

Status: Unit-tested on JVM across `:protocol`, `:server-core`, and `:client-core` using fake injectors, fake `IPowerManager`/`IWindowManager`/`SurfaceControl`/`DisplayControl` shims, `InMemoryUnlockPinStore`, and `JvmAesGcmEnvelopeCipher`-backed `FileUnlockPinStore`; real-device behaviour on sleeping, locked, and broken-display phones remains **Confirm on device** (`AGENTS.md` Rule 8).
Modules under test: `:protocol` (`DeviceAction`, `StatusKind`, `KeyCodes`, `ControlPacket`, `SecretRedactor`), `:server-core` (`SessionRescueCoordinator`, `DisplayPowerShim`, `KeepAwakeShim`, `KeyguardShim`, `AndroidDeviceStateController`, `CleanUp`, `CleanUpProcessGuardian`), `:client-core` (`UnlockPinStore`, `UnlockSequencer`, `ActiveUnlockHelper`, `SessionEngine`, `ActiveSessionMonitor`, `SessionState`).

---

## Rescue & Security Guarantees (`RQ-03`, `RQ-04`, `RQ-09`, `FUN-07`)

- **Wake (`ACTION_WAKE`)**: Injects `KEYCODE_WAKEUP` (`224`), never a `KEYCODE_POWER` toggle. On every connect, `:server-core` checks `isScreenInteractive()` and wakes the device if sleeping before snapshotting `SavedDeviceState`. If the display stays asleep, the server emits `STATUS(SCREEN_OFF, 1)` (and `0` once it wakes).
- **Keep awake while streaming**: `:server-core` acquires `IPowerManager.acquireWakeLock` (`SCREEN_BRIGHT_WAKE_LOCK | ON_AFTER_RELEASE`) via Binder (falling back to `Settings.Global.stay_on_while_plugged_in = 7`) while actively streaming, releases on `PAUSE`, and restores the baseline on exit and `kill -9` via `CleanUp`.
- **Display power (`DisplayPowerShim`)**: Turns physical panels off/on (`POWER_MODE_OFF` / `POWER_MODE_NORMAL`, fanned out across all physical display tokens on foldables; API 34+ `DisplayControl` from `/system/framework/services.jar` + `libandroid_servers.so`, API 26-33 `SurfaceControl`) while `VirtualDisplayBridge` + `ScreenEncoder` continue streaming. Restores baseline power—and always keeps interactive displays on—upon session exit or crash (`CleanUp`).
- **Opt-in Unlock Helper (`RQ-04`)**:
  - Server detects keyguard state (`IWindowManager.isKeyguardLocked()` with `dumpsys window policy` fallback) and emits `STATUS(SCREEN_LOCKED, 1/0)`.
  - Viewer stores PINs per-device in `FileUnlockPinStore` (`noBackupFilesDir`, `AndroidKeyStore` 256-bit `AES/GCM/NoPadding`, optionally user-auth-gated) only after `securityWarningAcknowledged = true` ("Storing a PIN reduces security...").
  - `UnlockSequencer` verifies `Features.SECURE_CHANNEL` + installed AEAD `SessionCipher`, runs `WAKE -> swipe up -> PIN digits -> ENTER` **at most once per `connect()`** (no automatic retry across repeated `STATUS(SCREEN_LOCKED, 1)` frames or `LINK_LOST` reconnects), zeros PIN buffers, and redacts key codes and PINs (`pin=****` / `<redacted>`).

---

## Owner Device Checks (`Confirm on device`)

### Prerequisites
1. Old phone (`M2101K6G` or target device, Android 11–17) prepared with Wireless/USB Debugging and a screen lock PIN (e.g. a temporary test PIN) configured.
2. `:server-core` dex jar (`./gradlew :server-core:assembleDexJar`) and viewer test harness or `:app-viewer` connected over ADB Wi-Fi / USB OTG.
3. Optional: another shell terminal open on the host (`adb logcat -v time`) to inspect logs and state transitions.

---

### M-S11A-01 — Wake on Connect & Keep Awake Past Display Timeout
- **Setup**: Set the old phone's screen timeout to 15 seconds. Put the old phone to sleep (press power button so display is off) without unlocking it.
- **Action**:
  1. Connect to the old phone and start a mirroring session.
  2. Do not touch the viewer or the old phone for at least 60 seconds (4× the normal screen timeout).
  3. Inspect `dumpsys power` on the old phone during the session, then disconnect and observe `dumpsys power` again after the 15-second timeout.
- **Expected**:
  - On connect, `:server-core` injects `KEYCODE_WAKEUP` and the lock screen lights up; if an OEM policy blocks wake, `STATUS(SCREEN_OFF, 1)` is emitted.
  - While streaming, `dumpsys power` shows `mWakeLocks` containing `VeloCast:StreamKeepAwake` (or `stay_on_while_plugged_in=7` if Binder wake lock was unavailable) and the stream does not go to sleep after 15 seconds.
  - On `PAUSE` or disconnect, the wake lock is released (`stay_on_while_plugged_in` restored to its pre-session baseline) and the phone sleeps normally after its configured timeout.

---

### M-S11A-02 — Display Power Off While Capturing & Normal Exit Restore
- **Setup**: Old phone awake and unlocked; mirroring session active (`DISPLAY_POWER=1`).
- **Action**:
  1. Send `DeviceAction.DISPLAY_POWER_OFF` from the viewer.
  2. Swipe and type on the viewer while looking at the old phone physically.
  3. Send `DeviceAction.DISPLAY_POWER_ON`, then turn off again (`DISPLAY_POWER_OFF`) and trigger a clean disconnect (`BYE`).
- **Expected**:
  - Physical panel on the old phone goes completely black (especially zero backlight bleed on AMOLED panels) while the viewer continues receiving smooth video frames and injecting touches/keys.
  - Viewer receives `STATUS(DISPLAY_POWER, 0)` on blanking and `STATUS(DISPLAY_POWER, 1)` when restored.
  - On clean disconnect while blanked, the old phone's physical display turns back on automatically because the device was interactive.

---

### M-S11A-03 — `kill -9` Crash Recovery via `CleanUp` Helper
- **Setup**: Mirroring session active on the old phone with physical panel turned off (`DeviceAction.DISPLAY_POWER_OFF`) and screen keep-awake active.
- **Action**:
  1. Find the `app_process` server PID on the old phone and run `adb shell kill -9 <pid>`.
  2. Wait 2 seconds and observe the old phone screen, `adb shell settings get global stay_on_while_plugged_in`, and `adb shell settings get system accelerometer_rotation`.
- **Expected**:
  - The out-of-process `setsid` `com.mastersoft.velocast.server.CleanUp` helper detects pipe EOF immediately when the server process dies.
  3. `CleanUp` restores the physical display power back ON, restores rotation lock settings, and restores `stay_on_while_plugged_in` if modified by the fallback path.

---

### M-S11A-04 — Opt-In Unlock Helper on Sleeping PIN-Locked Phone
- **Setup**: Store the temporary test PIN for the test device in `FileUnlockPinStore` (with `securityWarningAcknowledged = true` and also once with `RequireUserAuthentication` enabled); lock the old phone and let its screen sleep (`SCREEN_OFF` + `SCREEN_LOCKED`).
- **Action**:
  1. Connect from the viewer with `SECURE_CHANNEL` active.
  2. When testing credential-gated storage (`RequireUserAuthentication`), complete biometric/device-credential confirmation when prompted (or observe `CredentialAuthRequired` while unauthenticated).
  3. Observe the old phone screen and viewer `SessionState.Streaming.unlockAttemptState`.
- **Expected**:
  - Server reports `STATUS(SCREEN_LOCKED, 1)`.
  - Viewer executes `WAKE -> swipe up -> digit keys -> ENTER` **once** over the encrypted channel, unlocking the phone without touching it.
  - Server observes keyguard dismissal after `ENTER` and emits `STATUS(SCREEN_LOCKED, 0)`; viewer moves `unlockAttemptState` to `Succeeded`.
  - Inspect `logcat`, server stderr/log, and viewer `DiagnosticsRingBuffer`: zero PIN digits or key code integers appear anywhere (`pin=****` and `keyCode=<redacted>` only).
  - Inspect `/data/data/com.mastersoft.velocast/no_backup/velocast_unlock_pins/*.vlcp`: raw ciphertext contains no plaintext PIN digits and `allowBackup="false"` keeps it out of ADB/cloud backups.

---

### M-S11A-05 — Wrong-PIN Single-Attempt Lockout Safety
- **Setup**: Store an intentional wrong PIN (e.g. `0000`) in `FileUnlockPinStore`; lock the old phone with its real PIN.
- **Action**:
  1. Connect from the viewer and allow the Unlock Helper to submit the wrong PIN once.
  2. Temporarily drop Wi-Fi or send `adb shell kill -9 <server_pid>` to trigger `SessionEngine` auto-reconnect within the same session, and observe whether the viewer ever tries the PIN a second time.
- **Expected**:
  - The old phone rejects the wrong PIN once; server emits `STATUS(SCREEN_LOCKED, 1)`.
  - Viewer transitions `unlockAttemptState` to `LockedAfterAttempt` and does **not** retry automatically on repeated `STATUS(SCREEN_LOCKED, 1)` frames or after auto-reconnect, preventing Android's lock-screen exponential cooldown / wipe threshold.
