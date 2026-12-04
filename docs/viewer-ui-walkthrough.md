# Viewer UI Manual Walkthrough Notes (`S13A` + `S13B`)

Recorded manual verification checklist for PR review and physical-device sign-off (`Confirm on device`).

## 1. Fresh Install & Onboarding (`S13A`)
- Install `:app-viewer` on a clean device or clear app storage.
- Launch VeloCast: confirm edge-to-edge layout respects status bar and gesture/navigation bar insets (`API 36`), and Onboarding starts on card 1 of 3.
- Swipe through all 3 cards (`Control your old phone from here`, `Prepare the old phone first`, `Only the permissions you need`).
- Verify `Allow notifications` is optional and `ACCESS_LOCAL_NETWORK` is **not** requested on API <= 36 (`FUN-13`).
- Tap `Skip` (or `Get started` on card 3): confirm transition to **Old phones** (`Devices`) empty state with `Add old phone` CTA and `Screen already broken? Open Rescue guide`; relaunch app and confirm Onboarding is skipped.
- Open **Settings -> View introduction again** and confirm Onboarding reopens cleanly.

## 2. Pairing Wizard (`Add old phone`) & Prepare Check (`S13A`)
- Tap `Add old phone` from Devices.
- **QR pairing**: Confirm `Step 1 of 3` -> `Step 2 of 3`, QR matrix renders cleanly with high contrast, and scanning with the old phone (`Developer options -> Wireless debugging -> Pair device with QR code`) advances automatically to `Prepare check`.
- **6-digit code pairing**: Switch to `Pairing code`, confirm `FLAG_SECURE` prevents screenshots/recents preview while entering the code, submit empty/invalid port/short code to confirm inline validation errors, then pair with valid IP, port, and 6-digit code.
- **Wrong pairing code / network errors**: Enter an incorrect 6-digit code and confirm `ErrorPanel` renders plain-language message, single `Retry` fix button, `Details` expander, redacted `Copy diagnostics`, and `Open Rescue guide`.
- **USB cable (OTG)**: Plug in a USB OTG cable to an old phone and verify `CableDetected -> Authorising -> Ready`, plus `nonAdbUsbAttached` guidance when USB debugging is off.
- **Prepare check & Device details**: Confirm all 5 `PrepareStepId` `ChecklistRow`s run live, `Open old-phone instructions` explains steps needing the old screen, and `Device details` shows status, method, last session, authorisation age, battery, Host app version, `Connect`, `Wake`, `Edit name`, `Unlock helper`, and confirmed `Forget device`.

## 3. Connecting & Mirror Viewer (`S13B`)
- Tap `Connect` on a paired phone: confirm **Connecting** renders the `N of 4` progress ring and vertical `ProgressSteps` (`Device found`, `Authenticated`, `Starting mirror`, `Waking screen`).
- Tap `Cancel` mid-connect and verify the session disconnects cleanly and returns to **Devices**.
- Let a connection stall for **20 s** (e.g. target Wi-Fi off) and verify `ErrorPanel` appears with the specific stalled cause and `Open Rescue guide`.
- On **Mirror viewer**:
  - Confirm immersive full-screen mode hides system bars, screen stays awake (`FLAG_KEEP_SCREEN_ON`) while visible, and the `SurfaceView` letterboxes accurately to `VIDEO_SIZE` in portrait and landscape/rotations.
  - Confirm the performance **HUD is hidden by default**; toggle it on in Settings to verify corner placement (`TopStart`/`TopEnd`/`BottomStart`/`BottomEnd`) and live latency/bitrate readouts.
  - Tap `Controls` (`>= 48 dp`) to open `ToolboxSheet`: test `Back`, `Home`, `Recents`, `Wake`, `Screen off`, `Keyboard`, and `Screenshot`. Drag the sheet, reopen it, and confirm its offset is remembered.
  - Open the **Keyboard & paste** sheet (`Type & paste`): send ASCII and shifted text via `TEXT`, send `Enter`/`Backspace`, and tap `Paste from this phone` to confirm Unicode/emoji clipboard paste without logging text.
  - Verify **Screen off** banner (`Wake` one-tap fix), **Locked** banner (`Type PIN` and `Unlock helper` buttons), **Reconnecting** modal overlay with live countdown (`Retry now` / `Give up`), and **Paused** overlay when backgrounding (`ON_STOP` pauses, `ON_START` resumes).
  - Trigger **Screenshot** on API 29–36 (`Pictures/VeloCast` via `MediaStore` without storage permission) and on API 26–28 (`WRITE_EXTERNAL_STORAGE` prompt / `Pictures/VeloCast` or app external Pictures fallback), verifying captured PNG resolution matches stream `VIDEO_SIZE` (`FUN-11`).

## 4. Settings, Diagnostics, Rescue Guide & `SEC-08` (`S13B`)
- **Settings**:
  - Verify **Telemetry / Preview** card shows `Preview — no session data yet` with `--` values when idle (no fabricated `12 ms` / `60 FPS` / `8.0 Mbps`, closing `FUN-12`), and live readings during an active stream.
  - Toggle `Auto-connect on launch`, `Keep old phone awake`, choose `Quality` (`Auto`, `Balanced`, `Max`), and toggle `Show performance HUD`.
  - Under **Unlock helper**, tap `Set up PIN` -> confirm explicit security warning dialog (`Require this phone screen lock` toggle) -> enter 4–8 digit PIN on `PinPad` (`FLAG_SECURE` active, no digits in screenshots/logs) -> verify toggle & `Remove PIN` confirmation.
  - Under **Paired phones**, tap `Revoke` and confirm disconnection + removal of credentials and stored PIN.
  - Expand `Advanced` to confirm technical method notes (ADB/Shizuku/Root) and `Sync old-phone clipboard here` stay hidden from beginners; open `About & licences` dialog.
- **Diagnostics**: Verify `Last error`, `Latency & stream stats`, `Capability report`, `Hide IP addresses` toggle (default on), `DiagnosticsLog` filters, and `Copy`/`Share` with secret redaction and optional IPv4/IPv6 redaction.
- **Rescue guide**: Reach it from **Devices** empty state, **Guide** bottom tab, **Add old phone**, and every **ErrorPanel**. Step through all decision-flow branches, review the 4-step illustrated OTG-mouse walk-through and `Honest limits` section, and tap `Pair with USB cable`.
- **Legacy removal (`SEC-08`)**: Confirm `MirrorActivity` and `SettingsActivity` are deleted and absent from `AndroidManifest.xml`, leaving only `ConnectActivity` and `VeloCastQuickSettingsTileService` as exported entry points.

## 5. Responsive Layouts, Accessibility & TalkBack Pass
- **Phone (`360 dp`–`412 dp` Compact)**, **200% font scale**, & **Tablet/Foldable (`Expanded >= 840 dp`)**: Confirm zero text clipping, `>= 48 dp` touch targets across `Connecting`, `MirrorControls`, `Settings`, `Diagnostics`, and `RescueGuide`, and `NavigationRail` + two-pane `Devices` layout.
- **TalkBack & Accessibility Scanner checklist**:
  - Verify `ProgressSteps` announces `"N of 4"` and each step state (`Done` / `Current` / `Pending`).
  - Verify `MirrorViewerContent` live region announces `Connected`, `Screen off`, `Locked`, `Reconnecting`, and `Paused` transitions, and `Controls` + all 7 `ToolboxSheet` buttons are keyboard-focusable with visible labels.
  - Verify `PinPad` announces only `"N of M digits entered"` (never PIN digits), `RescueGuide` illustrations are hidden from TalkBack (`clearAndSetSemantics`), and `Diagnostics` capability rows pair icons with text labels.
