# PROGRESS

Update this file whenever you stop. The owner will say "Continue" and you resume from here.

## Current step
`S18B` Opus Audio Forwarding implemented on `step/S18b-audio-forwarding` behind `FeatureFlags.AUDIO_FORWARDING` (default `false`).

## Done (S18B)
- **Protocol (`:protocol`)**: Added `Features.AUDIO_OPUS` (`1 shl 6`), `MessageType.AUDIO` (`0x17`, `SESSION_ONLY`, max 16 KiB) with microsecond `ptsUs`/`captureUs` and `FrameFlags.CONFIG`/`RESET` rules, `AudioConfig` (validated sample rate/channels/CSD + RFC 7845 `buildOpusHead`), `AudioProtocolTest`, golden vector (`audio-opus-packet`), fuzz oracle, and `docs/protocol.md`.
- **Host Capture & Encoding (`:server-core`)**: Added `platform/AudioCaptureShim.kt` (`ShellAudioCaptureFactory` using `REMOTE_SUBMIX` reflection on Android 11+ as `com.android.shell`), dedicated-thread `AudioForwardingPipeline` + `AndroidMediaCodecOpusEncoder` (`audio/opus` 48 kHz stereo 128 kbps), bounded audio queue in `SessionFrameSink`, graceful `Status(DEGRADED, BIT_AUDIO, "audio")` fallback, R8 keep rules (`consumer-rules.pro` + `release-keep-check.gradle.kts`), and `AudioForwardingPipelineTest`.
- **Viewer Playback & UI (`:client-core`, `:designsystem`, `:app-viewer`)**: Added `AudioJitterBuffer` (bounded capacity + 120 ms latency cap dropping stale frames), `AudioPlayer` (`AsyncMediaCodecOpusDecoder` + `AndroidLowLatencyAudioTrackSink` `PERFORMANCE_MODE_LOW_LATENCY`), `SessionState.Streaming` / `ClientMediaSession` mute & status APIs, `FeatureFlags.AUDIO_FORWARDING` (`false` default), Settings -> Advanced toggle with `haptics.tick()`, `ToolboxSheet` Mute/Unmute tonal action (`ToolboxAction.AudioMute`) with accessible state labels, and unit tests (`AudioJitterBufferAndPlayerTest`, `MirrorViewerViewModelTest`, `SettingsViewModelTest`).

## Done (v2.2.1)
- **Thumbnail Disk Cache Race Fix (`:app-viewer`)**: Serialized `ThumbnailFetchCoordinator.clear()` and `writeDiskEntry()` via `diskMutex` + `cacheGeneration` so async `dir.deleteRecursively()` cannot wipe newly refreshed thumbnails, and stale pre-refresh in-flight writes are dropped; added `FileRecoveryViewModelTest` regression coverage.
- **Release Docs**: Added `## [2.2.1]` to `CHANGELOG.md` covering `:app-host` M3 Expressive redesign and `:app-viewer` recovery/UI/keep-alive polish; verified `docs/agent-context.md` remains 90 lines (`<= 100`).

## Done (v2.2.0)
- `S18A` — File & Photo Recovery + Unified Material 3 Expressive Rescue (`:protocol`, `:launcher-adb`, `:designsystem`, `:app-viewer`):
  - **Feature Flag (`FeatureFlags.FILE_RECOVERY`)**: Enabled by default (`FeatureFlags.FILE_RECOVERY = true`, `fileRecoveryEnabled = true` in `MirrorPreferences`), still toggleable under **Settings -> Advanced** (`SettingsViewModel` / `SettingsSections`).
  - **ADB `sync:` & Explorer/Backup Backend (`:launcher-adb`, `FileRecoveryGateway.kt`, `DeviceDataBackupCodec.kt`, `SafRecoveryStorage.kt`)**: Implemented `AdbSyncClient` (`STAT`, `LIST`, `listRecursive`, streaming `RECV` with `.velocast.part` resume + silent SHA-256 verification, and `measureDirectory` via `du -sk` with `listRecursive` fallback); `scanMediaFolders` grouping regular photo/video files across 7 Android media roots (`MediaFolderSummary`); full `/sdcard` explorer with non-blocking async folder size calculation and recursive folder copy preserving SAF hierarchy; `DeviceDataBackup` exporters for Contacts (`.vcf` vCard 3.0) and SMS/Call Logs (JSON/CSV) via ADB shell `content query` with OEM restriction detection and zero PII logging; and OOM-safe high-res preview / video frame extraction for Gallery Lightbox.
  - **Unified M3 Expressive Viewer UI (`FileRecoveryScreen`, `FileRecoveryControls`, `FileRecoveryItems`, `FileRecoveryDrilldown`, `FileRecoveryAdvancedContent`, `FileRecoveryLightbox`, `FileRecoverySheets`, `FileRecoveryViewModel`)**: Clean header (phone icon + device pill without status dot, Refresh, SAF destination pill), 2-segment `Photos & Videos` / `Advanced` switch (auto-hides on downward scroll and reveals on upward scroll or at top), 2-step Guided Setup card, Hero summary card + Sort sheet (`Date`/`Size`/`Name` + `↑/↓`), Grid ↔ List at both album and photo levels, zoomable Lightbox with single-file save, equal-height Advanced Device Data Backup bento cards (`IntrinsicSize.Min`) + flat standard `/sdcard` explorer list with `Date · items · size` metadata, floating `✕ Discard` / `Copy →` action dock in both modes, and consumer-friendly progress modal (no SHA-256 / `.velocast.part` jargon). Across `:designsystem` and `:app-viewer`, removed card borders/drop shadows in favour of M3 tonal surface hierarchy, unified typography scales/weights, and updated the floating nav bar so scrolled content flows behind the solid bordered pill with bottom clearance on all top-level screens.
  - **Unified M3 Expressive Host UI (`:app-host`)**: Redesigned `:app-host` to match `:app-viewer`'s pure flat tonal Material 3 Expressive design system (`HostAdaptiveChrome`, `HostTransitions`, `HostDoubleBackGuard`, floating pill nav bar with GPU-gliding indicator, `HostTopBar`, 2-second double-back exit guard, `LazyColumn` + `scrollBoundaryHaptics` + `VeloCastHaptics`), redesigned `StatusHomeScreen`/`StatusHomeSections`, `PrepareChecklistScreen`, `FirstRunScreen`, `AdvancedScreen`/`AdvancedSections`/`AdvancedDialogs`, `HostPrivacyAndLicencesScreen`, rebuilt `PairingHelperScreen` around the 3 new `16:9` editorial WebP step illustrations, modernized `strings.xml` to device-neutral copy, and refreshed Roborazzi snapshots and unit tests.
  - **Security & Tests**: Extended `SecretRedactor` to scrub user media paths and SAF URIs; added `AdbSyncServiceTest` (`du -sk` parsing & fallback, immediate stream cancellation on `RECV`/`tail`), `FileRecoveryViewModelTest` (media folder discovery, sort, lightbox, explorer async sizes & recursive copy, vCard/SMS/CallLog parsers & OEM restriction handling, immediate Pause/Cancel & `.velocast.part` cleanup, generation-guarded callbacks, monotonic/EWMA/throttled progress, and `RecoveryTransferNotifier`), `ViewerLaunchWiringTest` (`ACTION_OPEN_FILE_RECOVERY`), `ViewerNavigationTest` reachability tests, and `FileRecoveryScreenshotTest` Roborazzi snapshots. Added `RecoveryTransferNotifier` (`velocast_file_transfer` low-importance channel) for ongoing, completed, paused, and interrupted transfer alerts. Updated `docs/user-guide.md` and `docs/agent-context.md`.

## Shipped: v2.1.0 (S00–S17)
Tagged `v2.1.0`. Core capabilities shipped across `:protocol`, `:server-core`, `:client-core`, `:launcher-adb`, `:launcher-shizuku`, `:launcher-root`, `:designsystem`, `:app-viewer`, `:app-host`, and `:integration-tests`:
- Authenticated AEAD (`HKDF-SHA256` + `AES-256-GCM`) wire protocol, hardware H.264/H.265 screen capture, adaptive bitrate, seamless FPS/scale retargeting, and zero-alloc hot path.
- Rescue-first launching via Wi-Fi ADB, USB OTG ADB, Shizuku (`uid 2000`), and optional Root (`uid 0`) with Magisk boot recovery.
- Compose Material 3 Viewer (`:app-viewer`) and Host (`:app-host`) apps with Prepare checklist, Pairing helper, Rescue guide, Diagnostics, and R8/reproducible release builds.
- Full history lives in `CHANGELOG.md` and git history (`git log v2.1.0`).

## Next up (v2.2.0)
- [x] `S18A` — File & Photo Recovery + One-Tap Rescue Presets
- [x] `S18B` — Opus Audio Forwarding
- [ ] `S18C` — MP4 Screen Recording
- [ ] `S19` — Headless Screen-Off & Remote App Drawer
- [ ] `S20` — Play Flavor & Pro Entitlements

## Pending hardware checks
- `S18B` Opus Audio Forwarding on physical Android 11+ host + viewer: enable **Settings -> Advanced -> Audio forwarding**, verify media playback audio forwards over Wi-Fi/USB, verify Toolbox Mute/Unmute toggle, and verify graceful degradation on OEMs denying `REMOTE_SUBMIX`.
- `S18A` File & Photo Recovery on physical devices: enable **Settings -> Advanced -> File & photo recovery**, verify One-Tap Rescue Presets (`DCIM`, `Download`/`Documents`, WhatsApp/Telegram) over Wireless ADB and USB OTG, SAF `OpenDocumentTree` export, mid-transfer cancel/disconnect + resume (`.velocast.part`), and SHA-256 verification.
- 240 fps camera end-to-end latency measurement (`docs/perf-report.md`).
- 2-hour thermal soak on physical devices (`tools/soak/soak-2hour-stream.sh`).
- Signed release APK live Shizuku/ADB end-to-end check on physical devices.
