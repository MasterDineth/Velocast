# VeloCast Rescue Test Plan & Acceptance Traceability (`S16`)

This master test plan covers every rescue scenario, rescue situation, functional/security/performance requirement, and error-catalogue path in [`product-requirements.md`](product-requirements.md), and maps every acceptance criterion from **`S03` through `S11`** in [`steps.md`](steps.md) to its automated test or numbered manual test.

Execute this plan on at least **three distinct physical phone models** (see [`device-lab.md`](device-lab.md)) and record outcomes using the template in Section 6 (save as `docs/rescue-test-results.md`).

---

## 1. Rescue Acceptance Scenarios (`R1`–`R10`)

| ID | Setup | Steps | Expected Result | Automated Guard / Related Plan |
| --- | --- | --- | --- | --- |
| `R1` | Prepared old phone, screen off/asleep, locked with a PIN, opt-in Unlock Helper enabled with stored PIN | 1. Cold-start Viewer.<br>2. Tap **Connect** once for the prepared phone.<br>3. Do **not** touch the old phone. | Phone wakes via `KEYCODE_WAKEUP`, Unlock Helper swipes and submits PIN **at most once**, and live mirror appears within **<= 10 s** with zero on-device prompts (`RQ-01`..`RQ-04`). | `WakeKeepAwakeAndKeyguardTest`, `UnlockSequencerAndPinStoreTest`, [`rescue-session-test-plan.md`](rescue-session-test-plan.md) (`M-S11A-01`, `M-S11A-05`) |
| `R2` | Prepared old phone actively streaming to Viewer on Wi-Fi | 1. Switch old phone Wi-Fi **off** for `5 s`.<br>2. Leave Viewer open in the foreground.<br>3. Switch old phone Wi-Fi back **on**. | Viewer shows `Reconnecting` banner (`LINK_LOST` countdown, zero manual restart) and automatically resumes streaming within **<= 3 s** of Wi-Fi returning (`RQ-06`). | `LoopbackIntegrationTest.linkDownEightSecondsTransitionsToReconnectingAndRecovers`, `SessionEngineLivenessAndReconnectTest`, `tools/soak/chaos-wifi-flap.sh` |
| `R3` | Prepared old phone with Host app (`WRITE_SECURE_SETTINGS` granted), **no** secure screen lock | 1. Reboot the old phone.<br>2. Wait for Wi-Fi connection after boot.<br>3. Tap **Connect** on Viewer without touching old phone. | `BootReceiver` / `BootRecoveryCoordinator` re-enables `adb_wifi_enabled=1` (and Shizuku/Root starts server if enabled); mirror connects without touching the old phone (`RQ-05`, `RQ-17`). | `BootReceiverAndRecoveryTest`, [`host-keepalive-test-plan.md`](host-keepalive-test-plan.md) (`M-S08B-01`) |
| `R4` | Prepared old phone with Host app and **secure PIN/pattern lock enabled** | 1. Reboot old phone.<br>2. Attempt **Connect** **before** first unlock.<br>3. Unlock once (e.g., blind OTG keyboard PIN) and attempt **Connect** **after** first unlock. | Pre-unlock Direct-Boot behaviour (`L10`) is recorded accurately; if wireless debugging is gated until first unlock, Viewer displays `WIRELESS_OFF_AFTER_REBOOT` guiding the user to USB OTG or first unlock. | `BootReceiverAndRecoveryTest`, [`host-keepalive-test-plan.md`](host-keepalive-test-plan.md) (`M-S08B-02`) |
| `R5` | Prepared old phone with Wireless Debugging **off** (e.g., post-reboot) | 1. Connect Viewer to old phone via USB-C OTG cable.<br>2. Approve USB host permission if prompted and tap **Connect**. | `AdbUsbController` reaches `Ready`, launches server over USB, streams via `ADB_TUNNEL`, and Diagnostics reports `DataChannelMode.ADB_TUNNEL` (`Tunnel`). | `AdbUsbTransportFramingTest`, `AdbUsbLifecycleAndLauncherTest`, [`adb-usb-test-plan.md`](adb-usb-test-plan.md) (`M-S07C-01`..`04`) |
| `R6` | **Unprepared** old phone with **working display** and **dead touch** | 1. Open Viewer -> **Rescue guide**.<br>2. Follow the 4-step OTG-mouse walk-through to enable Developer Options, USB/Wireless debugging, and authorise Viewer.<br>3. Tap **Connect**. | User completes debugging enablement and authorization via OTG mouse; Viewer pairs/connects and mirrors normally (`RQ-11`). | `RescueGuideViewModelTest`, [`viewer-ui-walkthrough.md`](viewer-ui-walkthrough.md) |
| `R7` | Prepared old phone with **physically dead/black display** | 1. Connect from Viewer.<br>2. Open Keyboard sheet and type ASCII text (`Hello123!`) and mixed non-ASCII text (`Hello café 日本語 🌍`).<br>3. Paste clipboard text. | VirtualDisplay captures composed UI while panel is dead; ASCII types via key events, Unicode pastes via `ClipboardShim` + `KEYCODE_PASTE` with zero secret/text logging (`RQ-08`). | `TextInputMappingTest`, `ServerClipboardRoutingTest`, [`input-connect-test-plan.md`](input-connect-test-plan.md) (`M-S11B-01`..`03`) |
| `R8` | Old phone paired > 7 days ago with **Disable ADB authorization timeout** enabled during Prepare (`L1`) | 1. Advance clock / wait > 7 days without reconnecting.<br>2. Tap **Connect** from Viewer. | `adb_allowed_connection_time = 0` persists; Viewer connects using stored Keystore RSA key without re-prompting on the old phone (`L1`). | `PrepareRunnerTest`, `AdbKeyStoreAndSpake2Test`, [`adb-launch-test-plan.md`](adb-launch-test-plan.md) |
| `R9` | Viewer with **two paired old phones** (`Device A` Ready, `Device B` Offline) | 1. Launch Viewer with Auto-connect enabled.<br>2. Observe device list and status chips.<br>3. Select the ready device. | Chooser / device list displays per-phone `StatusChip` (`Ready`, `Needs attention`, `Offline`); tapping `Device A` connects cleanly (`RQ-12`). | `ConnectionCoordinatorTest`, `DevicesViewModelTest`, `ViewerSmokeInstrumentedTest` |
| `R10` | Active streaming session on LAN (`host_ip:27183`) | 1. From a second host on the LAN, run `./tools/security/security-check.sh --host <old-ip> --port 27183 --mode all`. | Port scan shows only `27183` open; unauthenticated & malformed probes receive **0 video/device bytes**, trigger per-IP backoff, and do **not** disturb the active session (`RQ-13`). | `SecuritySuiteTest`, `LoopbackIntegrationTest.handshakeAttackDoesNotDisruptActiveSessionAndTriggersBackoff`, `tools/security/security_probe.py` |

---

## 2. Rescue Situations Matrix (All 9 Situations in `product-requirements.md`)

| ID | Situation | Expected Outcome | Verification Steps & Pass Criteria |
| --- | --- | --- | --- |
| `RS-01` | Touch dead, display works | **Works** | Connect prepared phone (or use `R6` OTG-mouse route); verify touch/back/home/recents/text injection operates normally from Viewer. |
| `RS-02` | Display dead or black, touch works | **Works** | Verify VirtualDisplay still renders composed screen; tap Wake (`KEYCODE_WAKEUP`, never `KEYCODE_POWER`) and navigate UI normally (`R7`). |
| `RS-03` | Both display and touch unusable | **Works if prepared** | Verify zero-touch connect (`R1`), boot recovery (`R3`), and USB OTG fallback (`R5`) with zero taps on the old phone. |
| `RS-04` | Ghost or random touches from broken digitiser | **Partly** | Verify injected touches from Viewer still execute cleanly; confirm `Rescue guide` documents removing protector / power-cycling and honestly states OS hardware digitiser noise cannot be filtered by app. |
| `RS-05` | Phone rebooted since breaking | **Needs recovery** | Verify Host `BootReceiver` Wi-Fi recovery (`R3`), Shizuku/Root auto-start if configured, or USB OTG `ADB_TUNNEL` (`R5`) when Wireless Debugging is off (`L2`, `L3`). |
| `RS-06` | Secure lock screen after reboot (`L10`) | **Limited** | Record locked-boot vs post-unlock results (`R4`); confirm Viewer explains OTG blind keyboard PIN entry, Unlock Helper, or removing lock during Prepare. |
| `RS-07` | Debugging never enabled, display visible | **Rescue guide** | Walk `RescueGuideScreen` 4-step OTG-mouse flow (`R6`) and verify user can reach `Devices` -> `Add old phone` -> `Connect`. |
| `RS-08` | Debugging never enabled, display dead | **Very limited** | Confirm `RescueGuideScreen` and `Troubleshooting` state honest limits (external-display adapter, OTG keyboard + TalkBack, or hardware repair) without false promises. |
| `RS-09` | Phone does not boot | **Out of scope** | Confirm `RescueGuideScreen` states hardware repair is required first. |

---

## 3. Requirements & Error Catalogue Coverage (`RQ-01`..`RQ-17` & 11 Error Codes)

### 3.1 Product Requirements Verification (`RQ-01`..`RQ-17`)

| Req | Requirement | Automated / Scripted Verification | Manual Device Verification |
| --- | --- | --- | --- |
| `RQ-01` | One-tap connect (`<= 10 s` cold start) | `ConnectionCoordinatorTest`, `DevicesViewModelTest`, `ViewerSmokeInstrumentedTest` | `R1` (timed cold-start tap-to-first-frame) |
| `RQ-02` | Zero input on old phone after Prepare | `ServerSessionSecurityTest`, `PrepareRunnerTest`, `HostSmokeInstrumentedTest` | `R1`, `R3`, `R7`, `R8` |
| `RQ-03` | Automatic wake (`KEYCODE_WAKEUP`) & keep-awake | `WakeKeepAwakeAndKeyguardTest`, `StateRestoreAndCleanUpTest` | `M-S11A-01`, `M-S11A-02`, `M-S11A-04` |
| `RQ-04` | Opt-in Unlock Helper (max 1 attempt) & keyboard PIN | `UnlockSequencerAndPinStoreTest`, `SettingsViewModelTest` | `M-S11A-05` (correct + wrong PIN) |
| `RQ-05` | Reboot recovery (Host / Shizuku / Root / USB) | `BootReceiverAndRecoveryTest`, `ShizukuHostIntegrationTest`, `RootHostIntegrationTest` | `R3`, `R4`, `R5` |
| `RQ-06` | Auto-reconnect (>= 10 min backoff) | `LoopbackIntegrationTest.linkDownEightSecondsTransitionsToReconnectingAndRecovers`, `SessionEngineLivenessAndReconnectTest` | `R2`, `tools/soak/chaos-wifi-flap.sh` |
| `RQ-07` | Keep-alive (>= 8 h on charge without throttling/drain) | `KeepAliveServiceLifecycleTest` | `M-S08B-04`, `M-S08B-05`, `tools/soak/soak-2hour-stream.sh` |
| `RQ-08` | Text input (ASCII + Unicode clipboard paste) | `TextInputMappingTest`, `ServerClipboardRoutingTest`, `ClipboardSyncControllerTest` | `R7`, `M-S11B-01`..`03` |
| `RQ-09` | Display panel power off while mirroring & restore | `StateRestoreAndCleanUpTest`, `WakeKeepAwakeAndKeyguardTest` | `M-S11A-03`, `M-S11A-04` (`kill -9` restore) |
| `RQ-10` | Prepare wizard (< 5 min, automated ADB + Host fixes) | `ChecklistItemsTest`, `ChecklistEngineAndStatusTest`, `PrepareRunnerTest`, `HostSmokeInstrumentedTest` | Timed unfamiliar-user Prepare (`S14` owner check) |
| `RQ-11` | Illustrated Rescue guide + honest limits | `RescueGuideViewModelTest`, `ViewerScreensScreenshotPart4Test` | `R6`, `RS-07`..`RS-09` |
| `RQ-12` | Multiple phones (`Ready`, `Needs attention`, `Offline`) | `ConnectionCoordinatorTest`, `DevicesViewModelTest`, `DeviceStoreTest` | `R9` |
| `RQ-13` | Security (auth-first, AEAD, Keystore, revoke) | `SecurityCryptoTest`, `AeadFramingAndKeyStoreTest`, `FuzzTest`, `SecuritySuiteTest`, `tools/security/security_probe.py` | `R10`, `Settings` -> `Revoke` |
| `RQ-14` | Privacy (no telemetry by default; explicit diagnostics share) | `DiagnosticsViewModelTest`, `SettingsViewModelTest`, `LoggerTest` | `Settings` Telemetry Preview + `Diagnostics` export |
| `RQ-15` | Accessibility (TalkBack, 48 dp targets, AA contrast, 200% font) | `ThemeContrastTest`, `AccessibilitySemanticsTest`, `PseudoLocaleClippingTest`, Roborazzi screenshot suites | Accessibility Scanner & TalkBack pass on `:app-viewer` & `:app-host` |
| `RQ-16` | Performance (`< 80 ms` median / `< 150 ms` p95, `< 500 ms` recovery, 2 h soak) | `LoopbackIntegrationTest`, `FrameQueueTest`, `VideoFrameQueueTest`, `VideoDecoderInstrumentedTest` | `docs/perf-report.md` + `tools/soak/soak-2hour-stream.sh` |
| `RQ-17` | Optional hands-free boot (Shizuku & Root) | `ShizukuLauncherStateMachineTest`, `RootLauncherTest`, `RootSupervisorTest`, `MagiskBootScriptGeneratorTest` | `M-S09-01`..`04`, `M-S10-01`..`03` |

### 3.2 Error Catalogue Mapping (All 11 Codes)

Every error code is mapped in `ViewerErrorMapper` (`ViewerErrorMapperTest`), `SessionError` (`SessionErrorTest`), and `AdbErrorMapper` (`AdbErrorMappingTest`):
`DEBUGGING_OFF`, `WIRELESS_OFF_AFTER_REBOOT`, `DIFFERENT_NETWORK`, `AUTH_EXPIRED`, `NOT_PAIRED`, `SERVER_START_FAILED`, `INJECTION_DENIED`, `SCREEN_OFF`, `LOCKED`, `VERSION_MISMATCH`, `LINK_LOST`.
Verify `VERSION_MISMATCH` end-to-end via `LoopbackIntegrationTest.versionMismatchFailsCleanlyWithTypedError` and `INJECTION_DENIED` on a Xiaomi HyperOS device with *USB debugging (Security settings)* disabled (`L8`).

---

## 4. `S03`–`S11` Acceptance Criteria Traceability Matrix

| Step | Acceptance Criterion (`docs/steps.md`) | Automated Test(s) | Manual / Scripted Verification |
| --- | --- | --- | --- |
| `S03` | No network input processed before authentication | `ServerSessionSecurityTest`, `SessionGuardTest`, `SecuritySuiteTest.unauthenticatedConnectGetsZeroDataAndDoesNotAffectActiveSession`, `LoopbackIntegrationTest.handshakeAttackDoesNotDisruptActiveSessionAndTriggersBackoff` | `tools/security/security_probe.py --mode unauth` (`R10`) |
| `S03` | Send queue never exceeds 3 frames under 1 s stall; keyframe follows drop | `FrameQueueTest`, `SendPathStallAndPriorityTest`, `LoopbackIntegrationTest.stallOneSecondKeepsServerQueueBoundedAndRecoversWithKeyframe` | — |
| `S03` | After rotation, `VIDEO_SIZE` arrives before first new-size frame & touch maps correctly | `RotationStateMachineTest`, `TouchStateMachineTest`, `ViewportMapper` tests | `tools/soak/chaos-rotation-50.sh` |
| `S03` | State restore works after normal exit and after `kill -9` of server | `StateRestoreAndCleanUpTest` | `M-S11A-04` (live `kill -9` restore check) |
| `S03` | No `/data/local/tmp` paths, `println` calls, or silent `catch Throwable` | Detekt (`detekt` across all modules), `ServerArgsAndMainTest`, `LoggerTest` | CI `build-and-check` |
| `S04` | State machine tests cover every transition & back-off timing with fake clock | `SessionEngineTransitionsTest`, `SessionEngineLivenessAndReconnectTest`, `SessionEnginePauseResumeAndCancellationTest` | — |
| `S04` | 1 s induced stall never grows latency; dropped frame recovers `< 500 ms` | `LoopbackIntegrationTest.stallOneSecondKeepsServerQueueBoundedAndRecoversWithKeyframe`, `LoopbackIntegrationTest.dropThreeFramesTriggersKeyframeRecoveryUnder500Ms`, `VideoDecoderInstrumentedTest` | `S15` `docs/perf-report.md` |
| `S04` | Decoder survives truncated/corrupted streams and `CodecException` without freezing | `VideoDecoderTest`, `VideoFrameQueueTest` | — |
| `S04` | No stuck touches after pause, disconnect, or queue overflow | `TouchPipelineTest`, `ViewerTouchWiringTest`, `TouchStateMachineTest` | — |
| `S05` | Capability matrix covers >= Android 11, 13, 14, 16 + Xiaomi/Samsung ROM | `PlatformApiPolicyAndShimsTest`, `CapabilityProbeTest`, `CapabilitiesAndInjectionDeniedTest`, `FakeContextIdentityTest` | `tools/spike/run-shell-server.sh` (`M2101K6G` API 36 & `25019PNF3C` API 37 committed; `LAB-03`..`LAB-05` **Confirm on device**) |
| `S05` | Every failure has documented cause & fix or typed error | `CapabilitiesAndInjectionDeniedTest`, `docs/spike-shell-user.md` | `LAB-05` One UI & HyperOS `L8` check |
| `S05` | Server runs unprivileged-by-root on reference old phone | `tools/spike/results/M2101K6G-android36.json` (`7/7` supported), `ServerRunnerContextFreeTest` | Verified on `M2101K6G` (`S05B`) |
| `S06` | Unauthenticated/wrongly keyed client gets nothing & cannot affect active session | `ServerSessionSecurityTest`, `SecuritySuiteTest.unauthenticatedConnectGetsZeroDataAndDoesNotAffectActiveSession`, `LoopbackIntegrationTest.handshakeAttackDoesNotDisruptActiveSessionAndTriggersBackoff` | `R10`, `tools/security/security_probe.py` |
| `S06` | Replayed, reordered, or modified frames fail authentication | `AeadFramingAndKeyStoreTest`, `SecuritySuiteTest.replayAndReorderCapturedEncryptedFramesRejected` | — |
| `S06` | RFC test vectors pass for HKDF; AEAD uses unique nonces per direction | `SecurityCryptoTest`, `GoldenVectorTest`, `ClientSecurityWiringTest` | — |
| `S06` | No secret in logs, crash reports, or diagnostics | `LoggerTest`, `AeadFramingAndKeyStoreTest`, `DiagnosticsViewModelTest`, `AdbErrorMappingTest` | `Settings` & `Diagnostics` export inspection |
| `S07` | Fresh viewer pairs & mirrors unrooted Android 11 & 16 with no Host app | `AdbClientIntegrationTest`, `AdbLauncherTest`, `AdbDiscoveryStateMachineTest` | `M-S07A-01`..`06`, `M-S07B-01`..`04` (`LAB-01`, `LAB-03`) |
| `S07` | Prepare commands report per-item success or typed reason | `PrepareRunnerTest`, `PrepareCheckViewModelTest` | `M-S07B-03` |
| `S07` | Viewer reuses stored authorization after restart without prompting | `AdbKeyStoreAndSpake2Test`, `DeviceStoreTest` | `R8`, `M-S07A-04`, `M-S07B-04` |
| `S07` | USB OTG session works on at least one phone pair | `AdbUsbTransportFramingTest`, `AdbUsbLifecycleAndLauncherTest`, `DataChannelTransportTest` | `R5`, `M-S07C-01`..`04` |
| `S08` | Every checklist item unit-tested; `WRITE_SECURE_SETTINGS` fixes without input | `ChecklistItemsTest`, `ChecklistEngineAndStatusTest`, `HostSmokeInstrumentedTest.checklistDisplaysNeedsActionAndDoneStatesFromFakeSettingsReader` | `M-S08A-01`..`04` |
| `S08` | After reboot with Wi-Fi, wireless debugging returns or status says why not | `BootReceiverAndRecoveryTest`, `RegressionNotificationTest` | `R3`, `R4`, `M-S08B-01`, `M-S08B-02` |
| `S08` | `PairingProvider` rejects callers other than `uid 2000` or `0` | `PairingProviderTest` | Verified live on `M2101K6G` (`S08B`) |
| `S08` | Keep-alive costs measured (1 h+ on charge without throttling/drain) | `KeepAliveServiceLifecycleTest` | `M-S08B-04`, `M-S08B-05` (`81.5 s` baseline recorded; full 1 h / 2 h soak via `tools/soak/soak-2hour-stream.sh`) |
| `S09` | With Shizuku running, Host starts server after boot & viewer connects with no ADB | `ShizukuLauncherStateMachineTest`, `ServerRunnerContextFreeTest`, `VeloCastDiscoveryRecordTest`, `VeloCastDiscoveryAndResolverTest`, `ShizukuHostIntegrationTest` | `M-S09-01`..`04` |
| `S09` | Missing, stopped, or permission-denied Shizuku detected & explained; no crash | `ShizukuLauncherStateMachineTest`, `AdvancedViewModelTest` | `M-S09-01` |
| `S09` | Shizuku licences & versions in `docs/dependencies.md` | `verifyDependenciesAndLicenses` (`build.gradle.kts` / `gradle/dependency-license-check.gradle.kts`) | CI `build-and-check` |
| `S10` | Server starts after boot on rooted phone; crash restarts with back-off | `RootLauncherTest`, `RootSupervisorTest`, `MagiskBootScriptGeneratorTest`, `RootHostIntegrationTest` | `M-S10-01`..`03` |
| `S10` | State in `/data/adb/velocast` (`0700`) and nothing in `/data/local/tmp` | `RootServerCommandBuilderTest`, `MagiskBootScriptGeneratorTest` | `M-S10-01` |
| `S10` | Process matching uses exact `argv`; no substring kill | `ProcessMatcherTest`, `ServerStatusLineFormatterTest`, `ServerStatusProtocolTest` | `M-S10-02` |
| `S11` | Sleeping locked phone woken & unlocked by 1 tap with <= 1 PIN attempt | `WakeKeepAwakeAndKeyguardTest`, `UnlockSequencerAndPinStoreTest` | `R1`, `M-S11A-01`, `M-S11A-05` |
| `S11` | Display-off works while capture continues and restores on exit | `WakeKeepAwakeAndKeyguardTest`, `StateRestoreAndCleanUpTest` | `M-S11A-03`, `M-S11A-04` |
| `S11` | Typing and paste work for ASCII and non-ASCII text | `TextInputMappingTest`, `ServerClipboardRoutingTest`, `ClipboardSyncControllerTest` | `R7`, `M-S11B-01`..`03` |
| `S11` | PIN never in logs, backups, or screenshots; protected by Keystore | `UnlockSequencerAndPinStoreTest`, `LoggerTest` | `M-S11A-05` (`FLAG_SECURE` check) |

---

## 5. Additional S16 Automated & Soak Coverage Summary

- **Loopback Fault-Injection Integration (`:integration-tests`)**: `LoopbackIntegrationTest` (`stallOneSecondKeepsServerQueueBoundedAndRecoversWithKeyframe`, `dropThreeFramesTriggersKeyframeRecoveryUnder500Ms`, `linkDownEightSecondsTransitionsToReconnectingAndRecovers`, `handshakeAttackDoesNotDisruptActiveSessionAndTriggersBackoff`, `versionMismatchFailsCleanlyWithTypedError`, `delayJitterAndBandwidthCapStreamHealthy`).
- **Security Suite (`:integration-tests` + `tools/security/`)**: `SecuritySuiteTest` (`unauthenticatedConnectGetsZeroDataAndDoesNotAffectActiveSession`, `fuzzStreamParserAndControlChannelWithMalformedInputs`, `replayAndReorderCapturedEncryptedFramesRejected`, `portScanDuringIdleAndActiveSessionShowsOnlyIntendedPortOpen`) + `security_probe.py`.
- **Instrumentation Smoke (`:app-viewer`, `:app-host`)**: `ViewerSmokeInstrumentedTest`, `HostSmokeInstrumentedTest` (configured with Gradle Managed Device `pixel6Api34`).
- **Soak & Chaos (`tools/soak/`)**: `chaos-wifi-flap.sh`, `chaos-rotation-50.sh`, `soak-connect-disconnect-500.sh`, `soak-2hour-stream.sh`.

---

## 6. Device Test Results Table Template (`docs/rescue-test-results.md`)

Copy this template to `docs/rescue-test-results.md` when executing on at least three phone models.

```markdown
# VeloCast Rescue Test Results

- **Build / Commit**: `<git-sha>`
- **Tester**: `<name>`
- **Date**: `<YYYY-MM-DD>`

## Devices Tested
| Device ID | Model | Android / API | ROM | Method (ADB Wi-Fi / USB / Shizuku / Root) |
| --- | --- | --- | --- | --- |
| D1 | | | | |
| D2 | | | | |
| D3 | | | | |

## Rescue Scenarios (`R1`–`R10`)
| Scenario | D1 Result | D2 Result | D3 Result | Measured Timing / Notes |
| --- | --- | --- | --- | --- |
| R1 (Wake + 1-tap unlock <= 10 s) | | | | |
| R2 (5 s Wi-Fi off -> recover <= 3 s) | | | | |
| R3 (Reboot recovery, no lock) | | | | |
| R4 (Reboot recovery, secure lock) | | | | |
| R5 (USB OTG tunnel fallback) | | | | |
| R6 (Unprepared + OTG mouse rescue) | | | | |
| R7 (Dead display + ASCII/Unicode typing) | | | | |
| R8 (> 7-day auth timeout disabled) | | | | |
| R9 (Two phones chooser & status chips) | | | | |
| R10 (Unauthenticated LAN probe & port scan) | | | | |

## Soak & Chaos Runs (`tools/soak`)
| Script | Device | Parameters | Pass / Fail | Key Measurements (FD delta, RSS, Thermal) |
| --- | --- | --- | --- | --- |
| `chaos-wifi-flap.sh` | | 10 cycles, 5 s down | | |
| `chaos-rotation-50.sh` | | 50 rotations | | |
| `soak-connect-disconnect-500.sh` | | 500 cycles | | |
| `soak-2hour-stream.sh` | | 7200 s | | |
| `security-check.sh` | | idle + active | | |
```
