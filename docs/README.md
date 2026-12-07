# VeloCast Documentation Index

## End-User & Distribution
- [user-guide.md](user-guide.md) — end-user setup, one-time Prepare, rescue flows, reboot recovery, and FAQ (`S17`)
- [troubleshooting.md](troubleshooting.md) — troubleshooting guide keyed to the error catalogue (`S17`)
- [privacy.md](privacy.md) — exact on-device storage inventory, permissions, and zero-telemetry guarantees (`S17`)
- [play-policy-notes.md](play-policy-notes.md) — Google Play policy review notes (`S17`)
- [targeting-37.md](targeting-37.md) — Android 17 (API 37) `ACCESS_LOCAL_NETWORK` and platform migration notes (`S17`)

## Architecture, Protocol & Performance
- [architecture.md](architecture.md) — modules, launchers, secrets, state machine, reboot recovery
- [protocol.md](protocol.md) — wire protocol v2 framing, message payloads, handshake, validators, error codes, golden vectors
- [security.md](security.md) — threat model, `SESSION_SECRET` / `PAIRING_SECRET` lifecycle, HKDF-SHA256 key schedule, AES-256-GCM record framing, Android Keystore storage, and log redaction (`S06`)
- [perf-report.md](perf-report.md) — 60 s hardware benchmark matrix, H.265 vs H.264, ABR, zero-alloc proofs, production defaults, and 240 fps camera guide (`S15`)
- [reproducible-builds.md](reproducible-builds.md) — deterministic R8 dex jar & APK verification and caveats (`S17`)
- [spike-shell-user.md](spike-shell-user.md) — shell-user (`uid 2000`) capability matrix, failure analysis, and platform shim decisions (`S05`)
- [adb-library-decision.md](adb-library-decision.md) — evaluation of `libadb-android`, `dadb` (+ wireless-pairing forks), and the `:launcher-adb` in-house client (`S07A`)

## Device Lab, Test Plans & Walkthroughs
- [device-lab.md](device-lab.md) — physical device matrix, Gradle Managed Device (`pixel6Api34`), hardware/network setup, and lab run commands (`S16`)
- [rescue-test-plan.md](rescue-test-plan.md) — master rescue test plan (`R1`–`R10`, `RS-01`–`RS-09`, `RQ-01`–`RQ-17`), `S03`–`S11` acceptance traceability matrix, and device results table template (`S16`)
- [adb-pairing-test-plan.md](adb-pairing-test-plan.md) — manual real-device test plan for Wireless Debugging QR/code pairing, dynamic ports, and typed errors (`S07A`)
- [adb-launch-test-plan.md](adb-launch-test-plan.md) — manual real-device test plan for `AdbLauncher`, Wi-Fi tunnel fallback, `PrepareRunner`, and `DeviceStore` (`S07B`)
- [adb-usb-test-plan.md](adb-usb-test-plan.md) — manual two-phone test plan for USB OTG transport, authorisation dialog, auto-fallback, and target reboot recovery (`S07C`)
- [host-checklist-test-plan.md](host-checklist-test-plan.md) — manual real-device test plan for `:app-host` `ChecklistEngine`, `HostStatus`, local status query, and regression alerts (`S08A`)
- [host-keepalive-test-plan.md](host-keepalive-test-plan.md) — `S08B` observed Android 16 (`M2101K6G`) checks and owner device test plan for `KeepAliveService`, `BootReceiver`, `PairingProvider`, and `BootStatus`
- [shizuku-launcher-test-plan.md](shizuku-launcher-test-plan.md) — manual real-device test plan for `:launcher-shizuku` (`ShizukuLauncher`, `ServerUserService`), `_velocast._tcp` mDNS discovery, and post-reboot Shizuku binder wait (`S09`)
- [root-launcher-test-plan.md](root-launcher-test-plan.md) — manual real-device test plan for `:launcher-root` (`RootLauncher`, `RootSupervisor`, `ProcessMatcher`, `MagiskBootScriptGenerator`), persistent `libsu` shell, and `MY_PACKAGE_REPLACED` script regeneration (`S10`)
- [rescue-session-test-plan.md](rescue-session-test-plan.md) — manual real-device test plan for wake-on-connect, stream keep-awake, per-API display power off/on, `CleanUp` crash recovery, and opt-in Unlock Helper (`S11A`)
- [input-connect-test-plan.md](input-connect-test-plan.md) — manual real-device test plan for ASCII/Unicode `TEXT` input, clipboard sync, auto-connect, and reconnect (`S11B`)
- [viewer-ui-walkthrough.md](viewer-ui-walkthrough.md) — manual UI and TalkBack walkthrough for `:app-viewer` (`S13A` + `S13B`)
- [host-ui-walkthrough.md](host-ui-walkthrough.md) — manual UI and TalkBack walkthrough for `:app-host` (`S14`)

## Product, Design & Engineering Reference
- [product-requirements.md](product-requirements.md) — decisions, rescue scenarios, platform limits, requirements, and error catalogue
- [design-spec.md](design-spec.md) — principles, tokens, components, screens, copy, and accessibility
- [findings.md](findings.md) — the 51 audit findings and resolution traceability
- [steps.md](steps.md) — implementation steps with acceptance criteria
- [agent-context.md](agent-context.md) — compact codebase index (modules, key files/symbols, commands, and invariants)
- [dependencies.md](dependencies.md) — dependency, version, and licence record
- [../prompts/](../prompts/) — one prompt file per step and [prompts/templates.md](../prompts/templates.md)
