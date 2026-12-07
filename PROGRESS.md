# PROGRESS

Update this file whenever you stop. The owner will say "Continue" and you resume from here.

## Current step
v2.2.0 cycle — `S18A` (File & Photo Recovery + One-Tap Rescue Presets) implemented on `step/S18a-file-recovery`. Ready for physical-device verification and `S18B`.

## Done (v2.2.0)
- `S18A` — File & Photo Recovery + One-Tap Rescue Presets (`:protocol`, `:launcher-adb`, `:app-viewer`):
  - **Feature Flag (`FeatureFlags.FILE_RECOVERY`)**: Added `FeatureFlags.FILE_RECOVERY` defaulting to `false` in release, persisted in `MirrorPreferences`, and toggleable under **Settings -> Advanced** (`SettingsViewModel` / `SettingsSections`).
  - **ADB `sync:` Service (`:launcher-adb`)**: Implemented `AdbSyncClient` (`AdbClient.sync`) in `AdbSyncService.kt` supporting `STAT`, `LIST`, `listRecursive`, and streaming `RECV` over both Wireless ADB (`STLS`) and USB OTG transports with progress callbacks, partial-file resume (`shell_v2` `tail -c` with `RECV` skip-prefix fallback and stale-file invalidation), and SHA-256 verification (`sha256sum` when available).
  - **Viewer UI & SAF Export (`:app-viewer`)**: Built Material 3 `FileRecoveryScreen`, `FileRecoveryItems`, `FileRecoveryViewModel`, `AdbFileRecoveryGateway`, and `AndroidSafRecoveryDestinationFactory` using `DocumentsContract` (`OpenDocumentTree`) with zero broad storage permissions, One-Tap Rescue Presets (`DCIM`, `Download`/`Documents`, WhatsApp/Telegram), selectable grid/list with lazy thumbnail fetching, total selected size, cancel/resume `.velocast.part` support, and redacted error mapping reachable from `DeviceDetailsScreen` (including tablet two-pane) and `MirrorViewerScreen` toolbox.
  - **Security & Tests**: Extended `SecretRedactor` to scrub Android shared-storage user media paths, SAF document URIs, and path/filename labels; added `AdbSyncServiceTest`, `FileRecoveryViewModelTest`, `RescueProtocolTest` redaction test, and `ViewerNavigationTest` reachability tests. Updated `docs/user-guide.md` and `docs/agent-context.md`.

## Shipped: v2.1.0 (S00–S17)
Tagged `v2.1.0`. Core capabilities shipped across `:protocol`, `:server-core`, `:client-core`, `:launcher-adb`, `:launcher-shizuku`, `:launcher-root`, `:designsystem`, `:app-viewer`, `:app-host`, and `:integration-tests`:
- Authenticated AEAD (`HKDF-SHA256` + `AES-256-GCM`) wire protocol, hardware H.264/H.265 screen capture, adaptive bitrate, seamless FPS/scale retargeting, and zero-alloc hot path.
- Rescue-first launching via Wi-Fi ADB, USB OTG ADB, Shizuku (`uid 2000`), and optional Root (`uid 0`) with Magisk boot recovery.
- Compose Material 3 Viewer (`:app-viewer`) and Host (`:app-host`) apps with Prepare checklist, Pairing helper, Rescue guide, Diagnostics, and R8/reproducible release builds.
- Full history lives in `CHANGELOG.md` and git history (`git log v2.1.0`).

## Next up (v2.2.0)
- [x] `S18A` — File & Photo Recovery + One-Tap Rescue Presets
- [ ] `S18B` — Opus Audio Forwarding
- [ ] `S18C` — MP4 Screen Recording
- [ ] `S19` — Headless Screen-Off & Remote App Drawer
- [ ] `S20` — Play Flavor & Pro Entitlements

## Pending hardware checks
- `S18A` File & Photo Recovery on physical devices: enable **Settings -> Advanced -> File & photo recovery**, verify One-Tap Rescue Presets (`DCIM`, `Download`/`Documents`, WhatsApp/Telegram) over Wireless ADB and USB OTG, SAF `OpenDocumentTree` export, mid-transfer cancel/disconnect + resume (`.velocast.part`), and SHA-256 verification.
- 240 fps camera end-to-end latency measurement (`docs/perf-report.md`).
- 2-hour thermal soak on physical devices (`tools/soak/soak-2hour-stream.sh`).
- Signed release APK live Shizuku/ADB end-to-end check on physical devices.
