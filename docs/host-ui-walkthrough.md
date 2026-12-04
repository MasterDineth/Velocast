# Host UI Manual Walkthrough & TalkBack Notes (`S14`)

Manual verification checklist for PR review and real-device sign-off (`Confirm on device`) on `:app-host`.

## 1. First Run
- Clear `:app-host` app data and launch `HostMainActivity`.
- Confirm edge-to-edge layout (`API 36`) and `FLAG_SECURE` window protection.
- Confirm the warning banner states plainly that Prepare should be done while the screen still works.
- Swipe through all 3 cards (`Step 1 of 3` -> `Step 3 of 3`):
  1. `Turn on rescue settings once`
  2. `Pair your viewer` (mentions QR code or 6-digit pairing code)
  3. `Stay reachable`
- Tap `Skip` (or `Start` on card 3): confirm transition to **Prepare checklist (hub)**, and confirm relaunching the app skips First run.

## 2. Prepare Checklist (Hub)
- Confirm the progress bar and `"N of M required items ready"` label reflect live `HostStatus` from `ChecklistEngine`.
- Tap `Fix next item`:
  - Items fixable via `WRITE_SECURE_SETTINGS` (e.g. `Keep viewer authorisation`, `Stay awake while charging`) are repaired in-place and re-verified, showing `"Setting updated and verified."`.
  - Items requiring system Settings (`Developer options`, `USB debugging`, `Wireless debugging`, `Unrestricted battery`, `Allow notifications`, `Start after restart`, `Wi-Fi connected`) open the matching Settings page.
  - `Automatic setting repair` navigates to **Pairing helper** until granted.
  - `Optional background launcher` stays marked `Optional` and navigates to **Advanced** when tapped.
- Confirm plain-language copy throughout: uses `old phone` and `viewer`, with zero `ADB`, `Shizuku`, `Root`, `host`, `client`, or `daemon` jargon.
- Once all 10 required items are `Done`, tap `View status` to open **Status (home)**.

## 3. Pairing Helper
- Reach **Pairing helper** from `Pair a viewer` on **Prepare checklist**.
- Confirm `StepIndicator` shows `Step 1 of 3`, numbered steps 1–3 appear cleanly, and a Wi-Fi warning appears if Wi-Fi is disconnected.
- Tap `Open Wireless debugging`: confirm Developer options opens so the user can turn on Wireless debugging and either scan the viewer's QR code or enter the 6-digit code and port on the viewer.
- Complete pairing from `:app-viewer`: confirm `PairingProvider` receives `setPairing`, `PairingHelperViewModel` detects completion reactively (no polling), updates status to `Viewer paired successfully`, and advances back to **Prepare**.

## 4. Status (Home) & Notifications
- Confirm **Status** shows:
  - `StatusChip` + card for `Ready for rescue`, `Mirroring to viewer`, or `Needs attention`.
  - `Connection details`: Wi-Fi IP + port (`Copy address` button), plain-language connection method (`Standard wireless or cable`, `Background start after restart`, or `Elevated start after restart`), `Last viewer session`, and `Battery and power` (`XX% · Plugged in` / `On battery`).
  - `Standby behaviour` toggles: `Start after reboot` and `Keep awake while charging` (full-width `>= 48 dp` `ToggleRow`s).
- Regression check: toggle `Wireless debugging` off in system Settings and wait/resume Host:
  - Confirm high-importance alert notification (`Readiness alerts`) appears with a `Fix now` action that opens **Prepare** focused on `Wireless debugging`.
  - Confirm persistent `KeepAliveService` notification switches between `Old phone ready on charge` (`Open status` -> **Status**), `Mirroring to viewer` (`Open status` -> **Status**), and `Old phone needs attention` (`Fix now` -> **Prepare**).
  - Confirm **Status** switches to `Needs attention`, lists the regressed item with a `Fix` button, and tapping `Fix` repairs or opens Settings.

## 5. Advanced
- Open **Advanced** from the bottom bar / navigation rail or `Advanced launch & viewers`.
- Confirm **Launch method** radio (`ChoiceRow`) offers:
  - `ADB (Default)`
  - `Shizuku (Optional)` — reveals Shizuku state, exact next action, `Shizuku & boot guide` dialog, and contextual button (`Install Shizuku`, `Open Shizuku`, `Grant permission`, `Start via Shizuku` / `Stop Shizuku`).
  - `Root (Optional · Advanced)` — clearly labelled `Optional · Advanced`, with the `Security notice` banner visible (`uid 0` warning), `Root supervisor` status, `Check root access`, `Start/Stop root server`, and `Magisk boot auto-start` toggle.
- Confirm **Paired viewers**: shows Keystore pairing status and truncated old phone ID; tapping `Revoke` opens a plain-language confirmation dialog and deletes the pairing secret on confirm.
- Confirm **Logs and diagnostics**: `DiagnosticsLog` displays redacted entries (`SecretRedactor`), filter chips (`All`, `Info`, `Warning`, `Error`), `Copy`, `Share`, and `Clear logs`.
- Confirm **Reset**: tapping `Reset` opens a plain-language warning dialog and resets keys, preferences, keep-alive, and returns to **First run** on confirm.

## 6. TalkBack, 200% Font Scale & 360 dp Accessibility Notes
- **TalkBack pass**:
  - Headings (`Prepare this old phone`, `Pair your viewer`, `Rescue status`, `Advanced`) have `semantics { heading() }`.
  - Decorative icons (`FirstRunWarningBanner`, `PairingWifiWarning`, `RootSecurityWarningBanner`, nav icons) use `contentDescription = null`.
  - `StatusChip` pairs colour, icon, and text; `StepIndicator` announces `"Step X of 3"`; `PairingStatusBanner` uses `LiveRegionMode.Polite` to announce pairing completion automatically.
  - `ChecklistRow`, `ToggleRow`, `ChoiceRow`, `Copy address`, and Back icon buttons meet `>= 48 dp` minimum touch targets and expose full labels + state descriptions.
- **200% font scale & 360 dp width**:
  - Verified via Roborazzi golden screenshots (`Prepare_largeFont_360dp`, `Status_ready_largeFont_360dp`): every screen scrolls vertically without clipping or overlapping controls.
- **Light & Dark contrast**:
  - Verified using `VeloCastTheme` semantic tokens (`VeloCastTheme.colors.warningContainer`, `successContainer`, `MaterialTheme.colorScheme`) in both Light and Dark themes; run Accessibility Scanner on a real phone before final release sign-off.
