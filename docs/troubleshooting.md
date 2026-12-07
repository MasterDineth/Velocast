# Troubleshooting Guide (Error Catalogue)

Every user-facing error in **VeloCast** maps to a typed `ErrorCode` (`protocol/.../ErrorCode.kt`) and `ViewerErrorMapper` entry. Redacted technical details are shown under **Details** in the `ErrorPanel` and recorded in **Settings -> Diagnostics**.

---

## Error Catalogue (`ErrorCode` 1–11)

### `DEBUGGING_OFF` (`id = 1`)
- **UI message**: *"USB or Wireless debugging is off on the old phone."*
- **Buttons**: **Open Rescue guide** · **Connect USB cable**
- **Likely causes**:
  - Developer options, USB debugging, or Wireless debugging was switched off.
  - Battery saver or an OEM security cleaner disabled debugging.
- **How to fix**:
  1. Connect the phones with a USB OTG cable and tap **Connect USB cable** (USB debugging often remains on even if Wireless debugging is off).
  2. If both are off and the screen still works (or with a USB mouse via OTG), open **VeloCast Host -> Prepare** and fix **USB debugging** / **Wireless debugging**.

### `WIRELESS_OFF_AFTER_REBOOT` (`id = 2`)
- **UI message**: *"The old phone restarted, so wireless debugging switched off."*
- **Buttons**: **Connect USB cable** · **Open Rescue guide**
- **Likely causes**:
  - The old phone rebooted and stock Android disabled Wireless debugging on boot.
  - `BootRecoveryCoordinator` has not yet restored `adb_wifi_enabled` (e.g., `WRITE_SECURE_SETTINGS` was not granted, Wi-Fi has not reconnected, or the phone is waiting for first unlock).
- **How to fix**:
  1. Connect a USB cable between the viewer and old phone; **VeloCast** will switch to the USB OTG channel automatically.
  2. Once mirrored, unlock the old phone if needed and verify **Automatic setting repair** and **Start after reboot** in **VeloCast Host -> Prepare**.

### `DIFFERENT_NETWORK` (`id = 3`)
- **UI message**: *"The two phones are on different Wi-Fi networks."*
- **Buttons**: **Retry**
- **Likely causes**:
  - Viewer is on mobile data, VPN, or a different Wi-Fi SSID / guest VLAN with client isolation enabled.
  - Multicast/mDNS (`_adb-tls-connect._tcp`, `_velocast._tcp`) is blocked by the router.
- **How to fix**:
  1. Connect both phones to the same private Wi-Fi network and disable VPNs on both phones.
  2. If your router isolates Wi-Fi clients, use a mobile hotspot or connect via a **USB OTG cable**.

### `AUTH_EXPIRED` (`id = 4`)
- **UI message**: *"This viewer authorisation expired (7-day rule)."*
- **Buttons**: **Open Rescue guide**
- **Likely causes**:
  - Android revoked the viewer's ADB RSA key after 7 days because *Disable adb authorization timeout* (`adb_allowed_connection_time=0`) was off, or Wireless debugging paired devices were cleared.
- **How to fix**:
  1. If the screen works (or using a USB mouse), re-pair in **Add old phone** and ensure **Keep viewer authorisation** is **Done** in **VeloCast Host -> Prepare**.
  2. For USB OTG, check the old phone for the *"Allow USB debugging?"* prompt and tick **Always allow from this computer**.

### `NOT_PAIRED` (`id = 5`)
- **UI message**: *"This viewer is not paired with that phone."*
- **Buttons**: **Add old phone**
- **Likely causes**:
  - The paired device entry or `PAIRING_SECRET` was revoked on the Host (`Advanced -> Revoke`) or cleared on the Viewer.
- **How to fix**:
  - Tap **Add old phone** and pair again via QR code, 6-digit pairing code, or USB OTG while the old phone is unlocked.

### `SERVER_START_FAILED` (`id = 6`)
- **UI message**: *"The mirror service could not start."*
- **Buttons**: **Copy diagnostics**
- **Likely causes**:
  - `app_process` failed to bind TCP port `27183`, `velocast-server.jar` was blocked by SELinux/storage permissions, or Shizuku/Root launch timed out.
- **How to fix**:
  1. Tap **Copy diagnostics** and check **Settings -> Diagnostics** for the exact redacted stderr/status line.
  2. Verify the old phone runs Android 11+ (`minSdk 30`), reboot/reconnect USB OTG, or check **VeloCast Host -> Advanced** if using Shizuku or Root.

### `INJECTION_DENIED` (`id = 7`)
- **UI message**: *"This phone blocks touch control from debugging."*
- **Buttons**: **Open Rescue guide**
- **Likely causes**:
  - OEM firmware (such as Xiaomi/MIUI/HyperOS or ColorOS) requires a separate *USB debugging (Security settings)* / *Disable permission monitoring* toggle for `INJECT_EVENTS` as `uid 2000`.
  - Or a `FLAG_SECURE`/system overlay temporarily rejected an event.
- **How to fix**:
  1. On Xiaomi/MIUI/HyperOS, enable **USB debugging (Security settings)** in Developer options. On ColorOS/Realme UI, enable **Disable permission monitoring**.
  2. Otherwise use the **Open Rescue guide** USB mouse workaround or view-only mirroring.

### `SCREEN_OFF` (`id = 8`)
- **UI message**: *"The old phone screen is off."*
- **Buttons**: **Wake**
- **Likely causes**:
  - The old phone's display went to sleep and wake-on-connect did not wake it, or power was turned off via Toolbox **Screen off**.
- **How to fix**:
  - Tap **Wake** (sends `ACTION_WAKE` / `KEYCODE_WAKEUP`, never `KEYCODE_POWER`) or toggle **Keep old phone awake** in **Settings**.

### `LOCKED` (`id = 9`)
- **UI message**: *"The old phone is locked."*
- **Buttons**: **Unlock helper**
- **Likely causes**:
  - Keyguard is locked (`KeyguardShim`).
- **How to fix**:
  - Tap **Unlock helper** to configure or send your stored PIN (one attempt per connect), or swipe/enter the PIN directly on the mirrored screen if touch injection is active.

### `VERSION_MISMATCH` (`id = 10`)
- **UI message**: *"The viewer and the mirror service are different versions."*
- **Buttons**: **Retry**
- **Likely causes**:
  - A stale `velocast-server` process from an older VeloCast version (or Shizuku/Root APK) is still running on port `27183` and failed protocol negotiation (`ProtocolV2.VERSION`).
- **How to fix**:
  1. Update both **VeloCast** and **VeloCast Host** to the same release version.
  2. Stop any running server in **VeloCast Host -> Advanced** (or disconnect and reconnect via ADB so the viewer pushes the matching `velocast-server.jar`).

### `LINK_LOST` (`id = 11`)
- **UI message**: *"The connection was lost."*
- **Buttons**: **Retry now** · **Give up**
- **Likely causes**:
  - Wi-Fi roamed or dropped, USB OTG cable wiggled loose, or the `6 s` client silence watchdog / `20 s` server idle timeout fired.
- **How to fix**:
  - VeloCast automatically retries with exponential backoff (`1 s` to `15 s` cap, up to `10 min`). Tap **Retry now** to reconnect immediately or **Give up** to return to Devices.

---

## Pairing & Protocol Violations

| Code / Error | UI Cause | Fix |
| --- | --- | --- |
| `WRONG_PAIRING_CODE` | *"The 6-digit pairing code did not match."* | Generate a fresh code on the old phone's Wireless debugging screen and retry within 60 seconds. |
| `AUTH_FAILED` (`106`) | *"The connection received an unexpected response."* | Stored `PAIRING_SECRET` on viewer and host differ; revoke on both sides and pair again. |
| `BAD_MAGIC` (`105`), `MALFORMED_MESSAGE` (`100`), `UNKNOWN_MESSAGE_TYPE` (`101`), `UNEXPECTED_MESSAGE` (`102`), `MESSAGE_TOO_LARGE` (`103`), `TRUNCATED` (`104`) | Protocol violation (`100..112`) | Update both apps to matching versions; check **Diagnostics -> Copy** for the redacted error code. |
| `INVALID_POINTER` (`107`), `INVALID_COORDINATE` (`108`), `KEY_NOT_ALLOWED` (`109`), `VALUE_OUT_OF_RANGE` (`110`), `INVALID_POINTER_STATE` (`111`), `INVALID_TEXT` (`112`) | Invalid input/control frame rejected | Report a bug with redacted Diagnostics if reproducible on matching app versions. |

---

## Shizuku, Root & USB OTG Quick Checks

- **USB OTG cable detected on Host instead of Viewer**: Swap cable ends or open Android USB notification on the Viewer and select **Controlled by: This device**.
- **Shizuku says `Permission needed`**: Open **Shizuku -> Authorized applications** and enable **VeloCast Host**, or tap **Grant permission** inside **VeloCast Host -> Advanced**.
- **Root server crash loop**: If the root supervisor enters `StoppedAfterCrashLoop`, check **VeloCast Host -> Advanced -> Logs and diagnostics** (`RootLogOps`) for the exact `/data/adb/velocast/server.log` failure before retrying.
