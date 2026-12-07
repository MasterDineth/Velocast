# VeloCast (`com.mastersoft.velocast`) & VeloCast Host (`com.mastersoft.velocast.host`)

**Rescue-first Android-to-Android screen mirroring and remote control.**

VeloCast lets a working Android phone (**Viewer**, `minSdk` 26) mirror and control an older or damaged Android phone (**Host**, `minSdk` 30) over local Wi-Fi or a USB OTG cable—with **zero interaction needed on the old phone** after a one-time **Prepare** step.

- **ADB first**: Wireless Debugging (QR or 6-digit pairing code) and automatic USB OTG fallback (`:launcher-adb`) start the headless shell-user mirror server without root.
- **Optional Shizuku & Root**: `:app-host` supports optional Shizuku (`uid 2000`, `:launcher-shizuku`) and optional Magisk root (`uid 0`, `:launcher-root`) for background / boot-time readiness.
- **End-to-end authenticated encryption**: Mandatory `HKDF-SHA256` + `HMAC-SHA256` handshake (`HELLO` / `SERVER_HELLO` / `AUTH_PROOF`) and `AES-256-GCM` framing (`Features.SECURE_CHANNEL`) over TCP port `27183` or an ADB USB tunnel (`ADB_TUNNEL`). Secrets are stored only in `AndroidKeyStore`-backed storage under `noBackupFilesDir`.
- **Zero cloud / zero telemetry**: Everything runs directly between your two phones. See [docs/privacy.md](docs/privacy.md).

---

## Architecture & Modules

| Module | Role | Target / Min SDK |
| --- | --- | --- |
| `:protocol` | Pure Kotlin/JVM wire format (`VLC2`), handshake, `HKDF-SHA256`, `AES-256-GCM` framing, validators, `ErrorCode`, `SecretRedactor` | JVM 17 |
| `:server-core` | Headless `app_process` server (`Main`, `CapabilityProbeMain`, `CleanUp`), `ScreenEncoder` (H.264 CBR/VBR), 3-frame `FrameQueue`, `RotationStateMachine`, `BinderInjectorSink`, `platform/` hidden-API shims, built into deterministic R8-minified `velocast-server.jar` | `minSdk` 30, `compileSdk` 36 |
| `:client-core` | `SessionEngine` state machine, `MirrorClient`, `FrameBufferPool` / `ControlPacketPool`, capacity-6 `DROP_OLDEST` `VideoFrameQueue`, async `VideoDecoder`, `TouchPipeline`, `DeviceStore`, `UnlockPinStore`, `ConnectionCoordinator` | `minSdk` 26, `compileSdk` 36 |
| `:launcher-adb` | In-house Wireless Debugging SPAKE2+ / TLS 1.3 (`STLS`) client, `_adb-tls-*` NSD discovery, `AdbUsbTransport` (USB OTG), `AdbLauncher`, 5-step `PrepareRunner` | `minSdk` 26, `compileSdk` 36 |
| `:launcher-shizuku` | Shizuku state machine, `ServerUserService` (`uid 2000` Binder service), `_velocast._tcp` NSD advertiser | `minSdk` 30, `compileSdk` 36 |
| `:launcher-root` | Persistent `libsu` root shell, `flock`/`setsid` command builder, capped `60 s` crash supervisor, Magisk `service.d` boot script | `minSdk` 30, `compileSdk` 36 |
| `:designsystem` | Material 3 Compose theme (`VeloCastTheme`), tokens, 13 UI components, accessibility & Roborazzi screenshot tests | `minSdk` 26, `compileSdk` 36 |
| `:app-viewer` | **VeloCast** viewer app (`com.mastersoft.velocast`): onboarding, device list, QR/code/USB pairing, Prepare check, mirror viewer + toolbox + screenshots, Settings, Diagnostics, Rescue guide, Privacy & licences | `minSdk` 26, `targetSdk` 36 |
| `:app-host` | **VeloCast Host** companion app (`com.mastersoft.velocast.host`): First run, 12-item Prepare checklist, Pairing helper, Status home, Keep-alive FGS, Direct-Boot recovery, Advanced (ADB/Shizuku/Root), Privacy & licences | `minSdk` 30, `targetSdk` 36 |
| `:integration-tests` | Test-only loopback fault-injection proxy (`FaultInjectingTcpProxy`) and security test suite (`SecuritySuiteTest`) | JVM 17 / Android |

---

## Quick Start

1. Follow the **[User Guide](docs/user-guide.md)** to install **VeloCast Host** on the old phone and **VeloCast** on the viewer phone while the old phone's screen still works.
2. Complete the **Prepare** checklist on the old phone and pair the viewer (QR code, 6-digit pairing code, or USB OTG cable).
3. If the old phone's screen or touch later breaks, connect from the viewer over Wi-Fi or plug in a USB OTG cable (`A`–`C` / `C`–`C`) to rescue automatically.

---

## Building from Source

Prerequisites: JDK 17, Android SDK (`compileSdk 36`, `build-tools` 36.0.0+).

```bash
# Run formatting, module dependency rules, licence scan, detekt, lint, unit/integration tests, and release R8 keep-rule verification:
./gradlew check --console=plain

# Build debug APKs for both apps:
./gradlew assembleDebug

# Build R8-minified standalone server dex jar (server-core/build/outputs/dex/velocast-server.jar):
./gradlew :server-core:assembleDexJar

# Build R8-minified & shrunk release APKs (unsigned locally unless signing env vars are set):
./gradlew :app-viewer:assembleRelease :app-host:assembleRelease

# Verify bit-for-bit reproducible dex jar & release APKs:
./tools/release/check-reproducible.sh
```

Release signing uses `VELOCAST_KEYSTORE_PATH`, `VELOCAST_KEYSTORE_PASSWORD`, `VELOCAST_KEY_ALIAS`, and `VELOCAST_KEY_PASSWORD` environment variables (or CI secrets). `versionName` and `versionCode` are derived from `v*` git tags via [gradle/release-versioning.gradle.kts](gradle/release-versioning.gradle.kts).

---

## Documentation

- **[User Guide](docs/user-guide.md)** — installation, one-time Prepare, rescue flows, reboot recovery, and FAQ
- **[Troubleshooting](docs/troubleshooting.md)** — remedies keyed to every error in the Error Catalogue
- **[Privacy Policy](docs/privacy.md)** — exact data inventory, storage guarantees, and permissions
- **[Security Policy](SECURITY.md)** & **[Security Architecture](docs/security.md)** — threat model, crypto, and vulnerability disclosure
- **[Protocol Specification](docs/protocol.md)** — Protocol v2 (`VLC2`) wire format and control packets
- **[Architecture](docs/architecture.md)** & **[Shell-User Spike](docs/spike-shell-user.md)** — module boundaries and hidden-API capability matrix
- **[Changelog](CHANGELOG.md)** — release history
- **[Contributing](CONTRIBUTING.md)** — coding standards, tests, and PR checklist
- **[Targeting Android 17 (API 37)](docs/targeting-37.md)** & **[Play Policy Notes](docs/play-policy-notes.md)** — forward compatibility and distribution notes
