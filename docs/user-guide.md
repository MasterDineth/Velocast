# VeloCast User Guide

VeloCast lets you mirror and control an older or damaged Android phone (**old phone** / Host) from a working Android phone (**viewer**).

After a one-time **Prepare** setup while the old phone's screen still works, the old phone requires **zero touch input** during rescue.

---

## 1. Requirements & Installation

- **Viewer phone** (`VeloCast`, `com.mastersoft.velocast`): Android 8.0+ (`minSdk` 26). No root required.
- **Old phone** (`VeloCast Host`, `com.mastersoft.velocast.host`): Android 11+ (`minSdk` 30). No root required.
- **Network or cable**: Both phones on the same Wi-Fi network, **or** a USB cable (`USB-C to USB-C` or `USB-A` with an OTG adapter on the viewer phone).

Install the matching release APKs from GitHub Releases (verify `SHA256SUMS.txt`):

1. Install **VeloCast Host** on the old phone.
2. Install **VeloCast** on the viewer phone.

---

## 2. One-Time Prepare (While the Old Phone Still Works)

Do this before the old phone's screen or touch fails.

### Step A — Prepare the Old Phone (`VeloCast Host`)

1. Open **VeloCast Host** and read the **First run** notice.
2. On the **Prepare** tab, tap **Fix next item** repeatedly until all required items show **Done**:
   - **Developer options** and **USB debugging**: enable both in *Settings -> System -> Developer options*.
   - **Wireless debugging**: enable *Wireless debugging* in Developer options.
   - **Keep viewer authorisation**: disable *Disable adb authorization timeout* in Developer options so the 7-day ADB authorisation expiry does not revoke your viewer.
   - **Stay awake while charging**: keep the screen awake while plugged in so rescue starts reliably.
   - **Unrestricted battery** & **Allow notifications**: prevent Android from killing `KeepAliveService` and allow alerts if a setting regresses.
   - **Automatic setting repair (`WRITE_SECURE_SETTINGS`)** *(recommended)*: allows **VeloCast**'s Prepare check or an ADB command to let Host re-enable Wireless debugging automatically after a reboot.
3. Keep the old phone plugged into power and connected to Wi-Fi when left in standby.

### Step B — Pair the Viewer (`VeloCast`)

1. Open **VeloCast** on the viewer phone and tap **Add old phone** (`+`).
2. Choose one of three pairing options:
   - **QR code**: On the old phone open *Developer options -> Wireless debugging -> Pair device with QR code* and scan the QR shown in **VeloCast**.
   - **6-digit pairing code**: On the old phone tap *Pair device with pairing code* and enter the IP, port, and 6-digit code in **VeloCast**.
   - **USB cable (OTG)**: Connect the viewer phone to the old phone with a USB cable, approve the USB host prompt on the viewer, and accept **Allow USB debugging (Always allow from this computer)** on the old phone.
3. **VeloCast** automatically runs the 5-step **Prepare check** over ADB:
   - Pushes `velocast-server.jar`, verifies shell capabilities (`CapabilityProbe`), grants `WRITE_SECURE_SETTINGS` to `com.mastersoft.velocast.host`, sets `adb_allowed_connection_time=0`, and provisions the `PAIRING_SECRET` to `PairingProvider` (`content://com.mastersoft.velocast.host.pairing`).

### Step C — Optional: Unlock Helper PIN

If the old phone uses a numeric lock-screen PIN (4–8 digits) and you want to unlock it if the screen breaks:

1. In **VeloCast** (Viewer), open **Settings -> Unlock helper**.
2. Read and confirm the security notice (we recommend enabling **Require this phone screen lock** so biometric/PIN auth on the viewer gates decryption).
3. Enter the old phone's PIN on the secure `PinPad`.
4. **Safety rule**: VeloCast executes **at most one** unlock attempt per manual `Connect` tap and never auto-retries on a wrong PIN or reconnect.

---

## 3. Rescue Flows (When Screen or Touch Breaks)

### Scenario 1 — Screen broken or black, Wi-Fi still connected
1. Open **VeloCast** on the viewer phone and tap **Connect** (or use the Home shortcut / Quick Settings tile).
2. The viewer connects over Wireless Debugging, starts `velocast-server.jar` as `uid 2000`, wakes the display, and opens the mirror stream.
3. If the old phone is locked, tap **Unlock** on the lock banner (if Unlock helper is set up) or tap the digits on the mirrored lock screen if touch injection is supported.
4. Use the floating **Toolbox** button for **Back**, **Home**, **Recents**, **Wake**, **Screen off** (blanks the panel on supported devices while mirroring), **Keyboard / Paste**, and **Screenshot**.

### Scenario 2 — Touch broken on the old phone (before Prepare or if ADB wasn't set up)
1. Plug a **USB mouse** into the old phone using a USB OTG adapter.
2. Use the mouse cursor to unlock the old phone, enable Developer options / USB debugging / Wireless debugging, and complete Prepare.
3. Open **Guide** in **VeloCast** for the interactive rescue decision tree and illustrated OTG mouse steps.

### Scenario 3 — Wi-Fi disconnected or Wireless Debugging off
- Connect a USB cable between the viewer phone (USB host) and old phone (USB device).
- **VeloCast** automatically switches to **USB OTG** and tunnels all encrypted protocol traffic over ADB (`ADB_TUNNEL`), needing zero Wi-Fi.

---

## 3A. File & Photo Rescue

VeloCast can pull photos, videos, documents, and device backups directly from your old phone over Wireless ADB or USB OTG (`sync:`) without requesting broad storage permissions on the viewer.

1. **Open Files**: Tap the **Files** tab or tap **Recover files** from **Device details** (enabled by default in `v2.2.0`; can be toggled under **Settings -> Advanced -> File & photo recovery**).
2. **Guided Setup & Destination**: Pick your paired old phone in the top-left switcher, choose a destination folder on this phone via Android's system folder picker (Storage Access Framework), and tap **Load files from old phone**.
3. **Photos & Videos mode**:
   - Browse discovered media folders (`DCIM`, `Pictures`, `Movies`, WhatsApp, Telegram, `Download`) in **Grid** or **List** layout, sorted by **Date**, **Size**, or **Name** (ascending or descending).
   - Select whole folders or open an album to pick individual items, and long-press (or tap the preview icon) for a full-resolution zoomable lightbox preview with one-tap **Save this file**.
4. **Advanced mode**:
   - **Device Data Backup**: Export **Contacts** (`.vcf` vCard 3.0) and **SMS & Calls** (JSON/CSV) directly into your chosen folder when permitted by the old phone's firmware.
   - **Full File Explorer**: Browse `/sdcard`, inspect real folder sizes, select files or folders recursively, and copy them while preserving subfolder structure.
5. **Pause, cancel, or resume**: Use the floating dock (`✕ Discard` / `Copy →`) to start saving. You can pause or resume anytime without losing progress, while integrity checks run automatically in the background.

### Audio Forwarding (Optional · Android 11+)

VeloCast can forward playback audio from the mirrored device over the encrypted session using low-latency Opus (48 kHz stereo, 128 kbps).

1. **Enable in Settings**: Open **Settings -> Advanced** and turn on **Audio forwarding** (off by default). Reconnect your mirroring session to negotiate audio.
2. **Mute / Unmute**: While mirroring, expand the floating **Toolbox** and tap the **Mute audio / Unmute audio** icon.
3. **Graceful fallback**: If the mirrored device runs Android 10 or lower, or its firmware restricts shell playback capture, video mirroring continues normally and the audio control stays disabled.

---

## 4. Reboot Recovery

Android automatically turns **Wireless debugging** off whenever a phone restarts. VeloCast recovers from reboots in three layers:

1. **USB OTG fallback (works on every stock phone)**: Plug a USB cable between the viewer and old phone. USB debugging survives reboots; once the old phone boots (after First-Boot Unlock if FBE requires it), the viewer pushes/starts the server over USB.
2. **Host Direct-Boot recovery (`BootReceiver` + `WRITE_SECURE_SETTINGS`)**: If `WRITE_SECURE_SETTINGS` was granted during Prepare and **Start after reboot** is enabled, `BootRecoveryCoordinator` restores `adb_enabled=1` and `adb_wifi_enabled=1` with exponential backoff up to 10 minutes once Wi-Fi connects.
3. **Optional Shizuku / Root (in Host -> Advanced)**:
   - **Shizuku**: Community start-on-boot Shizuku forks or ADB-started Shizuku can run `ServerUserService` (`uid 2000`) and advertise `_velocast._tcp` over mDNS. Standard Shizuku stops on reboot on unrooted phones.
   - **Root (Optional · Advanced)**: Magisk `service.d` auto-start launches the server from `/data/adb/velocast` (`0700`/`0600`) after boot. Displays a `uid 0` security warning.

---

## 5. FAQ

**Does VeloCast require root?**
No. Standard ADB over Wireless Debugging and USB OTG work on stock, unrooted Android 11+ host phones. Root is strictly optional.

**Does VeloCast work over mobile data or the internet?**
No. VeloCast only operates on your local Wi-Fi network or over a direct USB cable. There are no cloud servers or relays.

**What happens if I revoke a viewer or reset Host?**
Revoking a paired phone deletes its `PAIRING_SECRET` from `AndroidKeyStore` storage on both sides (and removes any stored Unlock PIN on the viewer). The viewer can no longer authenticate until paired again while the old phone screen works.

**Why does `Screen off` not work on some phones?**
Blanking the physical display panel (`DisplayPowerShim`) uses internal `DisplayControl`/`SurfaceControl` APIs that some OEMs restrict for `uid 2000`. Check **Diagnostics -> Capability report** in the viewer to see which capabilities (`display_power`, `input_injection`, `clipboard`, etc.) your old phone's firmware supports.

**Why did touch stop working in a banking app or Permission dialog?**
Android flags `FLAG_SECURE` windows and certain OEM security overlays (such as MIUI *USB debugging (Security settings)*) to block shell-user input injection (`INJECTION_DENIED`). See [Troubleshooting](troubleshooting.md#injection_denied).
