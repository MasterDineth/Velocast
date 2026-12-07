# VeloCast Device Lab & Matrix (`S16`)

This document defines the physical device matrix, Gradle Managed Device configuration, hardware/network lab setup, and repeatable commands used to verify VeloCast across Android API levels and OEM ROMs.

---

## 1. Device Matrix

| Slot | Device / Emulator | Android / API | ROM / SoC / Privileges | Primary Roles Tested | Status |
| --- | --- | --- | --- | --- | --- |
| `LAB-01` | Xiaomi Redmi Note 10 Pro (`M2101K6G`) | Android 16 (API 36) | Custom AOSP (`BP4A.251205.006`), unrooted & Magisk-capable | Reference **old phone** (`:app-host` + `:server-core`): 7/7 `uid 2000` capabilities (`S05B`), `KeepAliveService` & `PairingProvider` (`S08B`), `ViewerSmokeInstrumentedTest` (`S13B`), `HostSmokeInstrumentedTest` (`S14`) | Verified (`S05B`, `S08B`, `S13B`, `S14`) |
| `LAB-02` | Xiaomi 15 Ultra (`25019PNF3C`) | Android 17 (API 37) | Xiaomi HyperOS `V816` (`CP2A.260605.016`), unrooted | Reference **viewer** (`:app-viewer`) and HyperOS target (`L8` *USB debugging (Security settings)* toggle, `S05B`, `VideoDecoderInstrumentedTest`) | Verified (`S05B`, `S04B`) |
| `LAB-03` | Android 11 phone (target OEM / AOSP) | Android 11 (API 30) | Unrooted (minimum `:app-host` & `:server-core` API level) | First-ever Wireless Debugging API 30 pairing (`S07A`), `SurfaceControl` display power (`API 30–33` path), `InputManager.getInstance()`, `WRITE_EXTERNAL_STORAGE` legacy checks | **Confirm on device** |
| `LAB-04` | Android 13 phone (AOSP / Pixel) | Android 13 (API 33) | Unrooted | `POST_NOTIFICATIONS` runtime grant, `DisplayManager` / `SurfaceControl` (`API 30–33`), reboot wireless debugging recovery (`L2`) | **Confirm on device** |
| `LAB-05` | Samsung Galaxy (One UI, Android 14+) | Android 14+ (API 34+) | Samsung One UI (stock, unrooted) | `DisplayControl` (`API 34+`), Samsung 6-arg `IClipboard` / `SemClipboardManager`, battery optimization OEM background limits | **Confirm on device** |
| `LAB-06` | Foldable or Tablet (Medium/Expanded width) | Android 14–16 (API 34–36) | Any multi-display or large-screen device | Multi-display `DisplayPowerShim` token fan-out, two-pane `DevicesScreen`, `NavigationRail`, rotation aspect-ratio letterboxing | **Confirm on device** |
| `LAB-07` | Rooted phone (Magisk) | Android 11–16 | Magisk (`uid 0`) | `RootLauncher`, `/data/adb/velocast` (`0700`/`0600`), `flock`, `RootSupervisor` crash recovery, `service.d` boot auto-start, `MY_PACKAGE_REPLACED` | **Confirm on device** |
| `GMD-01` | Gradle Managed Device (`pixel6Api34`) | Android 14 (API 34) | `aosp-atd` Pixel 6 (`app-viewer` & `app-host`) | CI / local emulator smoke suite (`ViewerSmokeInstrumentedTest`, `HostSmokeInstrumentedTest`) | Configured (`S16`) |

---

## 2. Physical Lab Hardware & Network Setup

1. **Clean 5 GHz Wi-Fi Access Point**:
   - Dedicated 5 GHz SSID with **client isolation disabled** for direct-TCP baseline latency, soak, and mDNS discovery (`_adb-tls-pairing._tcp`, `_adb-tls-connect._tcp`, `_velocast._tcp`).
2. **Client-Isolated / Guest Wi-Fi SSID**:
   - Secondary SSID with **AP client isolation enabled** (or firewall blocking peer-to-peer port `27183`) to verify `AdbLauncher` automatic fallback from `DIRECT_TCP` to `ADB_TUNNEL` (`S07B`).
3. **USB OTG Cabling & Peripherals**:
   - Known-good USB-C to USB-C data cable supporting USB Host / OTG mode between Viewer and Old Phone (`S07C`).
   - USB OTG adapter + wired USB mouse and USB keyboard for executing the Rescue Guide (`R6`) and blind PIN entry (`R4`).
4. **Power & Thermal Stability**:
   - Certified USB-PD / 5V 2A charger for the old phone during `KeepAliveService` and the 2-hour soak (`tools/soak/soak-2hour-stream.sh`).
   - Keep ambient temperature near 22–25 °C with phone case removed during thermal benchmarking.
5. **Latency Measurement Rig (for `S15` external camera validation)**:
   - 240 fps camera viewing both phones side-by-side displaying a millisecond timer (`tools/bench/`).

---

## 3. Lab & Emulator Execution Commands

### 3.1 Gradle Managed Device Smoke Tests (Local or KVM-enabled CI)

```bash
./gradlew :app-viewer:pixel6Api34DebugAndroidTest :app-host:pixel6Api34DebugAndroidTest \
  -Pandroid.testoptions.manageddevices.emulator.gpu=swiftshader_indirect --console=plain
```

### 3.2 Connected Physical Device Smoke & Instrumentation Tests

```bash
./gradlew :app-viewer:connectedDebugAndroidTest :app-host:connectedDebugAndroidTest --console=plain
```

### 3.3 Shell-User Capability Matrix Probe (`uid 2000`)

```bash
./tools/spike/run-shell-server.sh -s <serial>
# Outputs tools/spike/results/<MODEL>-android<API>.json
```

### 3.4 Live Security & Port-Scan Probe

```bash
# Run during idle and again during an active streaming session:
./tools/security/security-check.sh --host <phone-ip> --port 27183 --mode all -s <serial>
```

### 3.5 Soak & Chaos Scripts (`tools/soak`)

```bash
# 500 connect/disconnect cycles (leak check: FDs, threads, VirtualDisplays, codecs)
echo "<64-char-hex-secret>" | ./tools/soak/soak-connect-disconnect-500.sh -s <serial>

# 50 display rotations while streaming
./tools/soak/chaos-rotation-50.sh -s <serial>

# 10 Wi-Fi off/on flaps
./tools/soak/chaos-wifi-flap.sh -s <serial>

# 2-hour stream soak with memory & thermal CSV logging
echo "<64-char-hex-secret>" | ./tools/soak/soak-2hour-stream.sh -s <serial>
```
