# VeloCast docs

- [architecture.md](architecture.md) - modules, launchers, secrets, state machine, reboot recovery
- [protocol.md](protocol.md) - wire protocol v2 framing, message payloads, handshake, validators, error codes, golden vectors
- [product-requirements.md](product-requirements.md) - decisions, rescue scenarios, platform limits, requirements, error catalogue
- [design-spec.md](design-spec.md) - principles, tokens, components, screens, copy, accessibility
- [findings.md](findings.md) - the 51 audit findings and resolution traceability
- [steps.md](steps.md) - implementation steps with acceptance criteria
- [security.md](security.md) - threat model, `SESSION_SECRET` / `PAIRING_SECRET` lifecycle, HKDF-SHA256 key schedule, AES-256-GCM record framing, Android Keystore storage, and log redaction (`S06`)
- [spike-shell-user.md](spike-shell-user.md) - shell-user (`uid 2000`) capability matrix, failure analysis and platform shim decisions (`S05`)
- [adb-library-decision.md](adb-library-decision.md) - evaluation of `libadb-android`, `dadb` (+ wireless-pairing forks) and the `:launcher-adb` in-house client (`S07A`)
- [adb-pairing-test-plan.md](adb-pairing-test-plan.md) - manual real-device test plan for Wireless Debugging QR/code pairing, dynamic ports and typed errors (`S07A`)
- [adb-launch-test-plan.md](adb-launch-test-plan.md) - manual real-device test plan for `AdbLauncher`, Wi-Fi tunnel fallback, `PrepareRunner` and `DeviceStore` (`S07B`)
- [adb-usb-test-plan.md](adb-usb-test-plan.md) - manual two-phone test plan for USB OTG transport, authorisation dialog, auto-fallback and target reboot recovery (`S07C`)
- [host-checklist-test-plan.md](host-checklist-test-plan.md) - manual real-device test plan for `:app-host` `ChecklistEngine`, `HostStatus`, local status query and regression alerts (`S08A`)
- [host-keepalive-test-plan.md](host-keepalive-test-plan.md) - `S08B` observed Android 16 (`M2101K6G`) checks and owner device test plan for `KeepAliveService`, `BootReceiver`, `PairingProvider`, and `BootStatus`
- [shizuku-launcher-test-plan.md](shizuku-launcher-test-plan.md) - manual real-device test plan for `:launcher-shizuku` (`ShizukuLauncher`, `ServerUserService`), `_velocast._tcp` mDNS discovery, and post-reboot Shizuku binder wait (`S09`)
- [root-launcher-test-plan.md](root-launcher-test-plan.md) - manual real-device test plan for `:launcher-root` (`RootLauncher`, `RootSupervisor`, `ProcessMatcher`, `MagiskBootScriptGenerator`), persistent `libsu` shell, and `MY_PACKAGE_REPLACED` script regeneration (`S10`)
- [dependencies.md](dependencies.md) - dependency, version and licence record (agents keep it current)
- ../prompts/ - one prompt file per step and prompts/templates.md
