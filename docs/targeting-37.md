# Targeting Android 17 (API 37) Migration Notes

VeloCast v2.1.0 intentionally keeps `compileSdk = 36` and `targetSdk = 36` (`BLD-02`, `FUN-13`) while maintaining forward compatibility on Android 17 (API 37) devices and preview emulators. This document records the work required when raising `compileSdk` and `targetSdk` to `37`.

---

## 1. Local Network Permission (`android.permission.ACCESS_LOCAL_NETWORK`) — `FUN-13`

Android 17 introduces runtime enforcement of local-network access (`ACCESS_LOCAL_NETWORK`) for apps targeting API 37+.

- **Current state (`targetSdk = 36`)**:
  - `LocalNetworkPermissionGate` (`launcher-adb/.../LocalNetworkPermissionGate.kt`) centralizes the policy with `ENFORCEMENT_SDK_INT = 37`.
  - While `targetSdk < 37`, Android implicitly grants local-network access, so `ConnectActivity` does **not** trigger a premature runtime prompt.
- **Required changes for `targetSdk = 37`**:
  1. Declare `<uses-permission android:name="android.permission.ACCESS_LOCAL_NETWORK" />` in `app-viewer/src/main/AndroidManifest.xml` and `app-host/src/main/AndroidManifest.xml`.
  2. Wire an educational pre-prompt + runtime `ActivityResultContracts.RequestPermission()` flow in `ConnectActivity` and `HostMainActivity` whenever `LocalNetworkPermissionGate.status(context) == LocalNetworkPermissionStatus.REQUIRED` (before starting `NsdManager` discovery/advertising or opening LAN sockets to `192.168.x.x` / `10.x.x.x`).
  3. Map denied `ACCESS_LOCAL_NETWORK` cleanly in `AdbErrorMapper` / `ViewerErrorMapper` and `HostStatusRepository` (note: USB OTG `ADB_TUNNEL` over `127.0.0.1` loopback remains a viable fallback if local Wi-Fi permission is denied — verify loopback exemption on API 37 final SDK).

---

## 2. Dependency Upgrades Gated on `compileSdk 37`

Already tracked in [docs/dependencies.md](dependencies.md):
- `androidx.core:core-ktx`: `1.18.0` -> `1.19.1+` (requires `compileSdk 37`).
- `androidx.compose:compose-bom`: `2026.06.01` -> `2026.08.00+` (requires `compileSdk 37`).
- `org.lsposed.hiddenapibypass:hiddenapibypass`: `6.1` -> `6.2+` (requires `compileSdk 37`).

---

## 3. Native 16 KB Page Size Alignment (`ps16k`)

- Android 15–17 devices (including `android-37.1` `google_apis_playstore_ps16k` targets) enforce 16 KB ELF page alignment on native `.so` libraries bundled inside APKs.
- `:app-viewer` bundles Conscrypt JNI (`libconscrypt_jni.so` via `org.conscrypt:conscrypt-android:2.10.0`). Verify alignment with `zipalign -c -P 16 -v 4` / `llvm-objdump` during release verification when upgrading `targetSdk` or `conscrypt-android`.

---

## 4. Background, Foreground Service & Large-Screen Rules

- **Adaptive / large-screen resizability**: API 36/37 ignores fixed orientation/aspect-ratio restrictions on large screens (`sw600dp+`). Both apps already use `WindowSizeClass` (`Compact` / `Medium` / `Expanded`) and `enableEdgeToEdge()`, and should be re-tested across tablet/foldable multi-window resizing on API 37.
- **Foreground service (`KeepAliveService`)**: Re-verify `connectedDevice` foreground service eligibility and Boot/JobScheduler restrictions (`BootRecoveryJobService`) under API 37 `targetSdk` enforcement.
- **Hidden-API shims (`:server-core`)**: Re-run `tools/spike/run-shell-server.sh` / `.ps1` against `CapabilityProbeMain` on API 37 after final SDK release to confirm `DisplayControl`, `VirtualDisplayBridge`, `BinderInjectorSink`, `ClipboardShim`, and `KeyguardShim` remain `supported`.

## 5. Observed Android 17 (API 37) Emulator Verification (`S17`)

Verified on `Pixel_10_Pro` AVD (`android-37.1`, `sdk_gphone16k_x86_64`, 16 KB page size) while keeping `targetSdk = 36`:
- **R8-minified server dex jar (`velocast-server.jar`, 121,080 bytes)**: `tools/spike/run-shell-server.ps1` reported **7 / 7** `supported` capabilities (`virtual_display`, `input_injection`, `notification_shade`, `rotation`, `display_power` via `DisplayControl.getPhysicalDisplayToken`, `wake`, `clipboard`) as `uid 2000`.
- **Instrumentation smoke tests**: `:app-viewer:connectedDebugAndroidTest` (`ViewerSmokeInstrumentedTest`) and `:app-host:connectedDebugAndroidTest` (`HostSmokeInstrumentedTest`) passed on `Pixel_10_Pro(AVD) - 17`.
- **Signed R8 release APKs**: `app-viewer-release.apk` and `app-host-release.apk` (`versionCode=20100`, `versionName=2.1.0-rc.1`) installed and cold-launched (`ConnectActivity`, `HostMainActivity`) with `Status: ok` and zero `AndroidRuntime` errors.
