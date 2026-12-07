# Changelog

All notable changes to VeloCast and VeloCast Host are documented in this file.

## [2.1.0] — Release Engineering, Performance, Compose UI & Hardening

### Added & Improved
- **Performance, H.265/HEVC & adaptive bitrate (`S15`)**:
  - Optional hardware H.265/HEVC negotiation (`Features.HEVC`) when both encoder (`CodecSupport`) and decoder (`HardwareCodecSupport`) report hardware backing, with strict H.264 fallback (`HevcNalHelper`, `HevcSpsParser`).
  - Queue-depth and RTT-aware `AdaptiveBitrateController` (`PingRttTokenCodec` + `FrameQueue` backoff/recovery) and seamless live FPS / resolution scale retargeting (`CaptureSession.retarget` / `LiveEncoderCodec`) behind a `PixelCopy` frozen-frame overlay (`SurfaceFreezeOverlayController`).
  - Zero-allocation steady-state media & metrics hot path (`AeadFraming`, `SessionCipher`, circular-array `VideoFrameQueue`, pooled `VideoDecoder` queues, and HUD-gated `LazyMetricsStateFlow`), `WifiLowLatencyShim` / `ViewerWifiLowLatencyLock`, `tools/bench/` benchmark harness, and hardware benchmark results (`docs/perf-report.md`).
- **Viewer mirror polish (`fix/viewer-mirror-polish`)**:
  - Customizable `1 s` performance HUD (`FPS`, latency, and bitrate in `Mbps` or `MB/s`, plus corner and opacity preferences), compact draggable icon-only mirror controls rail, dismissible status banners, and clean IO-safe disconnect exit back to Devices.
- **Integration testing, security & coverage gates (`S16`)**:
  - Test-only `:integration-tests` module (`FaultInjectingTcpProxy`, `IntegrationServerHarness`, `LoopbackIntegrationTest`, and `SecuritySuiteTest`), standalone `tools/security/security_probe.py`, `tools/soak/` endurance/chaos scripts, JaCoCo coverage thresholds (`verifyCoverage`), dependency/licence scanner (`verifyDependenciesAndLicenses`), Gradle Managed Device (`pixel6Api34`) smoke tests, `docs/device-lab.md`, and `docs/rescue-test-plan.md`.
- **Release engineering & documentation (`S17`)**:
  - Enabled R8 minification and resource shrinking for `:app-viewer` and `:app-host`, plus R8-minified deterministic `:server-core:assembleDexJar` (`velocast-server.jar`) with keep-rule regression tests (`KeepRulesRegressionTest`, `verifyReleaseKeepRules`).
  - Tag-derived `versionName`/`versionCode` and CI-secret signing configuration (`gradle/release-versioning.gradle.kts`).
  - Release workflow (`.github/workflows/release.yml`) producing signed Viewer/Host APKs, `velocast-server.jar`, CycloneDX 1.5 SBOM (`tools/release/generate_sbom.py`), `SHA256SUMS.txt`, and reproducible-build verification (`tools/release/check-reproducible.sh`).
  - In-app **Privacy & licences** screen in both `:app-viewer` and `:app-host`, plus `docs/user-guide.md`, `docs/troubleshooting.md`, `docs/privacy.md`, `docs/reproducible-builds.md`, `docs/targeting-37.md`, `docs/play-policy-notes.md`, and Fastlane/F-Droid metadata.
- **Material 3 Compose UI & Design System (`S12`, `S13A`, `S13B`, `S14`)**:
  - `:designsystem` theme, tokens, accessible components, and Roborazzi golden screenshots.
  - `:app-viewer` Compose UI (onboarding, devices, QR/code/USB pairing, Prepare check, mirror viewer with Toolbox, Keyboard/Paste & stream-res screenshots, Settings with Unlock helper `PinPad`, redacted Diagnostics, and Rescue guide; removed legacy `MirrorActivity`/`SettingsActivity` per `SEC-08`).
  - `:app-host` Compose UI (`FLAG_SECURE`, First run, 12-item Prepare checklist, Pairing helper, Status home, and Advanced ADB/Shizuku/Root settings).
- **Rescue-first launchers & host readiness (`S07`–`S11`)**:
  - In-house Wireless Debugging SPAKE2+/TLS 1.3 (`STLS`) pairing, NSD discovery, `AdbUsbTransport` USB OTG + `ADB_TUNNEL` loopback channel, `PrepareRunner`, and encrypted `DeviceStore` (`devices.vcd`).
  - `:app-host` `ChecklistEngine`, `KeepAliveService` (`connectedDevice` FGS), Direct-Boot `BootReceiver`/`BootRecoveryCoordinator`, `PairingProvider`, optional `:launcher-shizuku` (`ServerUserService`), and optional `:launcher-root` (`libsu` + Magisk `service.d`).
  - Wake-on-connect, `KEYCODE_WAKEUP` vs `DisplayPowerShim`, keyguard state reporting, `UnlockSequencer` single-attempt PIN unlock, and clipboard sync.
- **Protocol v2, Security & Pipeline Hardening (`S01`–`S06`)**:
  - Pure-JVM `:protocol` (`VLC2`) with mandatory `HKDF-SHA256` handshake and `AES-256-GCM` framing (`SECURE_CHANNEL`), `AndroidKeyStore` secret protection, and `SecretRedactor`.
  - Headless shell-user (`uid 2000`) `:server-core` with `FakeContext`, `CapabilityProbe`, 3-frame `FrameQueue`, `RotationStateMachine`, `CleanUp` `setsid` crash guardian, and async `MediaCodec` `VideoDecoder` + `TouchPipeline`.
