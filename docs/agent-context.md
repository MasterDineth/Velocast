# VeloCast Agent Context (`S15` + `S17` + `S18A` + `S18B`)

## 1. Module Map & Dependency Rules
Enforced by `:verifyModuleDependencies` (`build.gradle.kts`):
- `:protocol` — Pure Kotlin/JVM (`java-library`); deps: none (no Android/AndroidX deps).
- `:server-core` — Android library + dex jar (`assembleDexJar`); deps: `:protocol` (no UI libs, no app `Context`).
- `:client-core` — Android library; deps: `:protocol`.
- `:launcher-adb` — Android library; deps: `:protocol`, `:client-core`.
- `:launcher-shizuku` — Android library; deps: `:protocol`, `:server-core`.
- `:launcher-root` — Android library; deps: `:protocol`, `:server-core`.
- `:designsystem` — Android Compose library; deps: none.
- `:app-viewer` — Application (`com.mastersoft.velocast`); deps: `:protocol`, `:client-core`, `:launcher-adb`, `:designsystem`.
- `:app-host` — Application (`com.mastersoft.velocast.host`); deps: `:protocol`, `:server-core`, `:launcher-shizuku`, `:launcher-root`, `:designsystem`.
- `:integration-tests` — Test-only library (`LoopbackIntegrationTest`, `SecuritySuiteTest`, `FaultInjectingTcpProxy`, `IntegrationServerHarness`); deps: `:protocol`, `:server-core`, `:client-core` (no module may depend on it).

## 2. Key Files & Public Symbols

### `:protocol` (`protocol/src/main/kotlin/com/mastersoft/velocast/protocol/`)
- `ProtocolV2.kt` — Magic `VLC2`, port `27183`, header/control sizes, `Features` (`SECURE_CHANNEL`, etc.), `FrameFlags`.
- `Enums.kt` — `DeviceAction` (`ACTION_DISPLAY_POWER_ON=4`, `ACTION_DISPLAY_POWER_OFF=5`, `ACTION_WAKE=6`), `StatusKind` (`SCREEN_OFF=9`, `SCREEN_LOCKED`/`LOCKED=2`, `DISPLAY_POWER=1`, `DEGRADED`, etc.), `TouchAction`, `KeyAction`, `LaunchMode`, `Codec`.
- `KeyCodes.kt` — Allow-listed Android key codes (`KEY_0..KEY_9`, `ENTER`, `WAKEUP`, `POWER`, `PASTE`), `forDigit()`, `isAllowed()`.
- `Validators.kt`, `Trackers.kt`, `ErrorCode.kt`, `ProtocolException.kt` — Strict frame/pointer/coordinate validation and typed wire error codes.
- `Handshake.kt`, `HandshakeMessages.kt`, `Authenticator.kt` — `ClientHandshake`, `ServerHandshake`, `Hello`, `ServerHello`, `AuthProof`, `HkdfAuthenticator`.
- `HkdfSha256.kt`, `SessionCipher.kt`, `AeadFraming.kt` — RFC 5869 HKDF, `AesGcmSessionCipher` (96-bit nonces, auto-rekey), `AeadRecordWriter`/`Reader`.
- `FrameHeader.kt`, `FrameIo.kt`, `ControlPacket.kt`, `ControlIo.kt`, `SessionMessages.kt`, `MediaMessages.kt`, `PingRttTokenCodec.kt` — Binary frame/control codecs (`ControlPacket.toString()` redacts `KEY` `param`), `AudioConfig`/`MessageType.AUDIO` (`Features.AUDIO_OPUS`), `PING`/`PONG` RTT correlation token, and `Features.HEVC` (`Authenticator.kt`).
- `KeyStore.kt`, `SecretRedactor.kt` — `EncryptedFileKeyStore`, `EnvelopeCipher`, `KeyStoreSecurityException`, `SecretRedactor` (scrubs secrets/hex/PINs).
- `VeloCastDiscoveryRecord.kt` — `_velocast._tcp` mDNS TXT codec (`id`, `pv`, `m`).

### `:server-core` (`server-core/src/main/kotlin/com/mastersoft/velocast/server/`)
- `Main.kt`, `ServerArgs.kt`, `SecretReader.kt` — `app_process` entry point, CLI flags, `--secret-from-stdin` reader (zeroizes buffer).
- `ServerRunner.kt`, `ServerLauncher.kt`, `SessionGuard.kt` — TCP accept loop, `ServerRunner` lifecycle/hooks, auth-first preemption + per-IP backoff.
- `ServerSession.kt`, `SessionResources.kt`, `SessionRescueCoordinator.kt` — Single-owner session loop, wake-on-connect (`KEYCODE_WAKEUP`), `pollOnInputReleased()`, `SCREEN_OFF`/`SCREEN_LOCKED` status, keep-awake.
- `ScreenEncoder.kt`, `AudioPipeline.kt`, `EncoderSettings.kt`, `CodecSupport.kt`, `H264NalHelper.kt`, `HevcNalHelper.kt`, `LiveEncoderCodec.kt`, `AdaptiveBitrateController.kt`, `FrameQueue.kt`, `SessionFrameSink.kt` — H.264/H.265 CBR/VBR encoder, dedicated-thread Opus audio capture/encoder (`AudioForwardingPipeline`), live IDR/retarget hot-swap, queue+RTT adaptive bitrate, bounded video/audio drop queues, priority control writer.
- `InputInjector.kt`, `TextInputProcessor.kt`, `ServerClipboardSync.kt`, `RotationStateMachine.kt`, `LocalStatusSocketServer.kt` — Pointer/key/action injection, `Virtual.kcm` ASCII typing + non-ASCII clipboard paste, echo-suppressed clipboard sync, rotation rebuilds, `@velocast_server_status_<port>` / `_active` status & UID-verified `STOP` socket.
- `CleanUp.kt`, `CleanUpProcessGuardian.kt` — Out-of-process `setsid` crash guardian restoring rotation, display power, and `--stay-on`.
- `CapabilityProbe.kt`, `CapabilityProbeMain.kt`, `platform/AndroidCapabilityProbeBackend.kt` — 7-capability shell-user probe (`virtual_display`, `input_injection`, `notification_shade`, `rotation`, `display_power`, `wake`, `clipboard`).
- `platform/FakeContext.kt`, `platform/PlatformWorkarounds.kt`, `platform/PlatformApiPolicy.kt` — `ActivityThread` bootstrap, `com.android.shell` `FakeContext` / `ShellIdentity`, and API 26–37 reflection strategies.
- `platform/VirtualDisplayBridge.kt`, `platform/BinderInjectorSink.kt`, `platform/RotationWatcherShim.kt`, `platform/ClipboardShim.kt` — Hidden-API shims for capture, input, rotation, clipboard.
- `platform/DisplayPowerShim.kt`, `platform/DeviceStateController.kt`, `platform/KeepAwakeShim.kt`, `platform/KeyguardShim.kt`, `platform/WifiLowLatencyShim.kt`, `platform/AudioCaptureShim.kt` — API 34+ `DisplayControl` / API 26–33 `SurfaceControl` multi-display power, interactive-safe restore, `IPowerManager` wake lock / `stay_on` fallback, `IWindowManager.isKeyguardLocked` + cached `dumpsys` fallback, Wi-Fi low-latency mode lock, and Android 11+ shell `REMOTE_SUBMIX` audio capture shim (`ShellAudioCaptureFactory`).

### `:client-core` (`client-core/src/main/kotlin/com/mastersoft/velocast/client/`)
- `SessionEngine.kt`, `ActiveSessionMonitor.kt`, `SessionHandshakeRunner.kt`, `SessionContracts.kt`, `SessionState.kt`, `SessionError.kt` — Single-owner session state machine (`SessionEngineHandle`), reconnects, `wake()`/`setDisplayPower()`/`sendText()`/`sendClipboard()`, `SessionState.Streaming` (`isScreenOff`, `isScreenLocked`, `unlockAttemptState`).
- `ConnectionCoordinator.kt`, `ClipboardSyncController.kt` — Process-scoped auto-connect / chooser / reconnect coordinator and encrypted viewer<->host clipboard sync controller (`viewerToHostOnPaste=true`, `hostToViewerEnabled=false`).
- `MirrorClient.kt`, `StreamTransport.kt`, `FrameBufferPool.kt`, `ControlPacketPool.kt` — Pooled AEAD `StreamTransport` (`ControlCommand.Key.toString()` redacts `keyCode`).
- `VideoFrameQueue.kt`, `VideoDecoder.kt`, `AudioJitterBuffer.kt`, `AudioPlayer.kt`, `HardwareCodecSupport.kt`, `H264SpsParser.kt`, `HevcSpsParser.kt`, `TouchPipeline.kt`, `ViewportMapper.kt` — Capacity-6 `DROP_OLDEST` video ring queue, async `MediaCodec` video/Opus audio decoders, 120 ms bounded `AudioJitterBuffer` + low-latency `AudioTrack` sink, coalesced touch pipeline.
- `SessionMetrics.kt`, `ClientMediaSession.kt`, `bench/{BenchmarkModels,BenchmarkFrameLogger,BenchmarkExporter}.kt` — Primitive telemetry + `LazyMetricsStateFlow`, `DiagnosticsRingBuffer` (redacted), high-level media facade, benchmark CSV/stage aggregator (`tools/bench`).
- `AndroidKeyStoreSecretStore.kt`, `DeviceStore.kt`, `DeviceStoreCodec.kt` — `AndroidKeyStore` secret store and `EncryptedFileDeviceStore` (`devices.vcd` in `noBackupFilesDir`).
- `UnlockPinStore.kt`, `UnlockSequencer.kt` — `FileUnlockPinStore` (Keystore + optional `AuthGatedAndroidKeyStoreEnvelopeCipher`, warning gate), `UnlockSequencer`, `ActiveUnlockHelper` (single attempt/connect).
- `VeloCastDiscovery.kt`, `AndroidVeloCastNsdBackend.kt`, `HostEndpointResolver.kt` — `_velocast._tcp` NSD discovery and endpoint resolution.

### `:launcher-adb` (`launcher-adb/src/main/kotlin/com/mastersoft/velocast/launcher/adb/`)
- `AdbClient.kt`, `AdbConnectionSession.kt`, `AdbWireProtocol.kt`, `AdbTlsSupport.kt`, `AdbPairingProtocol.kt`, `Spake25519.kt`, `AdbQrPayload.kt` — Wireless Debugging SPAKE2+ pairing & `STLS` TLS 1.3 client.
- `AdbKeyStore.kt`, `AndroidPubkeyCodec.kt`, `AdbSecretScrubber.kt`, `AdbErrors.kt` — Keystore ADB RSA key persistence, error mapping (`AdbFailure.AccessRevoked`), log scrubbing.
- `AdbDiscovery.kt`, `AndroidNsdBackend.kt`, `LocalNetworkPermissionGate.kt` — `_adb-tls-pairing._tcp` / `_adb-tls-connect._tcp` NSD + API 37 permission gate.
- `AdbUsbTransport.kt`, `AndroidUsbHostBackend.kt`, `AdbUsbController.kt`, `AdbUsbState.kt` — USB OTG bulk ADB transport and hotplug/auth state machine.
- `AdbLauncher.kt`, `AdbTunnelSocket.kt`, `AdbServerJarSource.kt`, `PrepareRunner.kt`, `AdbSyncService.kt` — `ServerLauncher` (Wi-Fi + USB OTG tunnel fallback), `HostPairingBridge` (host access-revocation check), SHA-256 push, 5-step `PrepareRunner`, ADB `sync:` (`LIST`/`STAT`/`RECV`) pull/resume and `du -sk` / `listRecursive` directory sizing (`AdbSyncClient`, `AdbDirectoryUsage`).

### `:launcher-shizuku` (`launcher-shizuku/src/main/kotlin/com/mastersoft/velocast/launcher/shizuku/`)
- `ShizukuLauncher.kt`, `ShizukuFacade.kt`, `AndroidShizukuFacade.kt`, `ShizukuState.kt` — Shizuku state machine (`NotInstalled`, `NotRunning`, `PermissionNeeded`, `Ready`) and `UserService` binding.
- `ServerUserService.kt`, `ServerUserServiceRuntime.kt`, `HostServiceAdvertiser.kt` — `uid 2000` Binder `UserService` (pipes `PAIRING_SECRET` in RAM) and `_velocast._tcp` NSD advertiser.

### `:launcher-root` (`launcher-root/src/main/kotlin/com/mastersoft/velocast/launcher/root/`)
- `RootLauncher.kt`, `RootShell.kt`, `RootServerCommandBuilder.kt`, `RootSupervisor.kt` — Persistent `libsu` shell, `setsid`/`flock` command builder, capped `60 s` crash supervision.
- `ProcessMatcher.kt`, `LocalSocketRootServerStatusQuery` (`RootServerStatusQuery.kt`), `MagiskBootScriptGenerator.kt`, `RootBootScriptManager.kt`, `RootPaths.kt`, `RootLogOps.kt` — Exact `/proc/<pid>/cmdline` matching, `/data/adb/velocast` (`0700`/`0600`), `service.d` script generator.

### `:designsystem`, `:app-viewer`, `:app-host`
- `designsystem/.../theme/` — `VeloCastTheme` (`VeloCastTheme.colors`, `VeloCastTheme.motion`, optional dynamic colour), `LightVeloCastColorScheme`/`DarkVeloCastColorScheme`, `VeloCastSemanticColors` (`success`/`warning`/`info`/`hudScrim`), `VeloCastTypography` (Roboto 24/32, 20/28, 16/24, 12/16), `VeloCastShapes` (8/12/20/28 dp), `Spacing` (4 dp grid, `minTouchTarget=48.dp`), `VeloCastIcons` (`ic_vc_*` drawables), `VeloCastHaptics`, `ScrollBoundaryHaptics` (`Modifier.scrollBoundaryHaptics`).
- `designsystem/.../components/` — `StatusChip` (`DeviceStatus`), `DeviceCard`, `StepIndicator`, `ChecklistRow` (`ChecklistStatus`), `ProgressSteps` (`ProgressStepItem`, `StepState`), `ErrorPanel`, `ToggleRow`, `ChoiceRow` (`ChoiceOption`), `EmptyState`, `DiagnosticsLog` (`DiagnosticLogEntry`, `LogLevel`), `PinPad` (`FLAG_SECURE`), `Hud` (`HudCorner`, hidden by default), `ToolboxSheet` (`ToolboxAction`/`ToolboxActionSpec`/`toolboxActionSpec`), `PrivacyAndLicencesView`.
- `designsystem/src/debug/.../gallery/` — `ComponentGallery` & `@VeloCastPreviews` (Light, Dark, 200% font, 360 dp); verified via `ThemeContrastTest`, `AccessibilitySemanticsTest`, `PseudoLocaleClippingTest` (`en-XA`), and Roborazzi (`verifyRoborazziDebug`).
- `app-viewer/.../VeloCastViewerApplication.kt`, `FeatureFlags.kt`, `ViewerLaunchContract.kt`, `VeloCastQuickSettingsTileService.kt`, `ViewerSessionNotification.kt`, `RecoveryTransferNotifier.kt`, `ViewerConnectionActionReceiver.kt`, `ViewerWifiLowLatencyLock.kt`, `ConnectActivity.kt`, `MirrorPreferences.kt` (`StreamQualityPreset` `AUTO=8M`, `BALANCED=6M/0.75x`, `MAX=12M`, `hudEnabled=false`, `fileRecoveryEnabled=true`, `enabledToolboxActions`), `DiagnosticsSupport.kt` (`ViewerDiagnosticsTracker`, `DiagnosticsExporter`), `screenshot/MirrorScreenshotCapturer.kt` (`FUN-11`), `src/debug/.../bench/{BenchmarkActivity,BenchmarkRunner,BenchmarkViewModel,BenchmarkScreen,AndroidDeviceTelemetryReader}.kt` — Process-scoped coordinator, feature flags, Compose `ConnectActivity` (`enableEdgeToEdge` + `WindowSizeClass`), Wi-Fi low-latency lock, shortcuts/QS tile/notification wiring, stream-res screenshots, redacted diagnostics, and debug benchmark mode (`tools/bench`).
- `app-viewer/.../ui/` — Type-safe navigation (`navigation/ViewerRoutes.kt`, `ViewerAdaptiveChrome.kt`, `ViewerNavHost.kt`, `DoubleBackGuard.kt`), error mapping (`error/ViewerErrorMapper.kt`), gateways & ViewModels (`viewmodel/ViewerGateways.kt`, `ViewerSecondaryGateways.kt`, `FileRecoveryGateway.kt`, `SafRecoveryStorage.kt`, `DeviceDataBackupCodec.kt`, `OnboardingViewModel`, `DevicesViewModel`, `AddDeviceViewModel`, `PrepareCheckViewModel`, `DeviceDetailsViewModel`, `ConnectingViewModel`, `MirrorViewerViewModel`, `FileRecoveryViewModel`/`FileRecoveryModels`/`FileRecoveryCoordinators`, `SettingsViewModel`, `DiagnosticsViewModel`, `RescueGuideViewModel`), Compose screens (`OnboardingScreen`, `DevicesScreen`, `AddDeviceScreen`, `PrepareCheckScreen`, `DeviceDetailsScreen`, `ConnectingScreen`, `MirrorViewerScreen`/`MirrorSurfaceHost`/`MirrorViewerOverlays`, `FileRecoveryScreen`/`FileRecoveryControls`/`FileRecoveryItems`/`FileRecoveryDrilldown`/`FileRecoveryAdvancedContent`/`FileRecoveryLightbox`/`FileRecoverySheets`/`FileRecoveryDialogs`/`FileRecoveryTransferIndicator`/`FileRecoveryTransferSheet`, `SettingsScreen`/`SettingsSections`/`SettingsToolboxSection`/`SettingsDialogs`, `DiagnosticsScreen`, `RescueGuideScreen`, `PrivacyAndLicencesScreen`), debug fake launcher (`src/debug/.../DebugFakeSessionLauncher.kt`), smoke test (`ViewerSmokeInstrumentedTest`), and Roborazzi tests (`verifyRoborazziDebug`). Legacy `MirrorActivity`/`SettingsActivity` deleted (`SEC-08`).
- `app-host/.../HostMainActivity.kt`, `HostPreferences.kt`, `DaemonController.kt`, `HostSecretStore.kt`, `checklist/ChecklistEngine.kt`, `keepalive/KeepAliveService.kt`, `boot/BootReceiver.kt`, `boot/BootRecoveryCoordinator.kt`, `pairing/PairingProvider.kt`, `status/HostStatusRepository.kt`, `notification/RegressionNotifier.kt` — Host Prepare checklist, keep-alive FGS, Direct-Boot recovery, pairing/session/access-revocation provider (`setPairing`/`recordSession`/`checkAccess`), Shizuku/Root launch, Compose `HostMainActivity` (`FLAG_SECURE` + edge-to-edge + deep links).
- `app-host/.../ui/` — Type-safe navigation (`navigation/HostNavigationContract.kt`, `HostRoutes.kt`, `HostNavHost.kt`, `HostAdaptiveChrome.kt`, `HostTransitions.kt`, `HostDoubleBackGuard.kt`), gateways & ViewModels (`viewmodel/HostGateways.kt`, `AndroidHostGateways.kt`, `AndroidHostAdvancedGateway.kt`, `FirstRunViewModel`, `PrepareChecklistViewModel`, `PairingHelperViewModel`, `StatusHomeViewModel`, `AdvancedViewModel`), M3 Expressive Compose screens (`FirstRunScreen`, `PrepareChecklistScreen`, `PairingHelperScreen` with 16:9 WebP step illustrations, `StatusHomeScreen`/`StatusHomeSections`, `AdvancedScreen`/`AdvancedSections`/`AdvancedDialogs`, `HostPrivacyAndLicencesScreen`), Roborazzi screenshots (`verifyRoborazziDebug`), `HostSmokeInstrumentedTest`, and `src/debug/.../BenchmarkStimulusActivity.kt`. Legacy XML layout & `HostShizukuCardController` deleted (`S14`).

## 3. Gradle Commands & Static Analysis Rules
- Scoped check (preferred while iterating): `./gradlew :<module>:check --console=plain` (or `:<module>:testDebugUnitTest`).
- Fast protocol tests: `./gradlew :protocol:test`.
- Dex jar build: `./gradlew :server-core:assembleDexJar` (R8-minified, deterministic ZIP timestamps).
- Release & signing: `./gradlew :app-viewer:assembleRelease :app-host:assembleRelease` (`gradle/release-versioning.gradle.kts` reads git tag + `VELOCAST_KEYSTORE_*` env vars; `tools/release/check-reproducible.sh` + `tools/release/generate_sbom.py`).
- Final gate (run once before finishing): `./gradlew check` (runs `spotlessCheck`, `verifyModuleDependencies`, `verifyDependenciesAndLicenses`, `verifyReleaseKeepRules`, `detekt`, Android `lint`, unit & `:integration-tests` suites), `./gradlew verifyCoverage`, and `./gradlew assembleDebug`.
- Device lab, security & soak scripts: `tools/security/security_probe.py` (`security-check.sh`/`.ps1`), `tools/soak/` (`VeloCastCycleClient.java`, `chaos-wifi-flap.sh`, `chaos-rotation-50.sh`, `soak-connect-disconnect-500.sh`, `soak-2hour-stream.sh`).
- Formatting & Detekt (`config/detekt/detekt.yml` + defaults): ktlint max line length `100`, no trailing commas, alphabetical imports (`./gradlew spotlessApply`); Detekt enforces `TooManyFunctions <= 11`, `ReturnCount <= 2`, `LongMethod <= 60`, `CyclomaticComplexMethod <= 14`, `ThrowsCount <= 2`, `MagicNumber`, no broad `catch (_: Throwable)`.

## 4. Hard Security & Protocol Invariants
- **Auth before input/data**: Zero network frames or input accepted before `HELLO`/`SERVER_HELLO`/`AUTH_PROOF` (`HMAC-SHA256` with `HKDF-SHA256` key over `SHA-256(transcript)` verified via `ConstantTime.equals`); mandatory `Features.SECURE_CHANNEL` (`AES-256-GCM`).
- **No secret/PIN logging**: Never log secrets, `PAIRING_SECRET`/`SESSION_SECRET`, PIN digits, or `KEY` codes (`ControlPacket.toString()`, `ControlCommand.Key.toString()`, `SecretRedactor`, `DiagnosticsRingBuffer`); pass secrets via `--secret-from-stdin` or Binder RAM, never argv.
- **At-rest storage**: Store secrets and unlock PINs only under `Context.noBackupFilesDir` encrypted with `AndroidKeyStore` 256-bit `AES/GCM/NoPadding`; `allowBackup="false"`. Root state lives only in `/data/adb/velocast` (`0700`/`0600`).
- **Wake vs Power**: `ACTION_WAKE` injects `KEYCODE_WAKEUP`, never `KEYCODE_POWER`. Interactive displays must always be restored by `DeviceStateController` and `CleanUp` on exit or `kill -9`.
- **Unlock Helper**: Requires explicit `UnlockHelperSecurityWarning` acknowledgement; sends digits only when `SECURE_CHANNEL` + `isSessionEncrypted` are active; executes at most **one** PIN sequence per `connect()` (never auto-retries on wrong PIN or `LINK_LOST` reconnects).
- **Platform isolation**: `:server-core` uses zero UI libs/app `Context` (`FakeContext` `com.android.shell`); hidden APIs live strictly in `server-core/.../platform/` with per-API policies and capability probes.
