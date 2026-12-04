# Viewer UI Manual Walkthrough Notes (`S13A`)

Recorded manual verification checklist for PR review and physical-device sign-off (`Confirm on device`).

## 1. Fresh Install & Onboarding
- Install `:app-viewer` on a clean device or clear app storage.
- Launch VeloCast: confirm edge-to-edge layout respects status bar and gesture/navigation bar insets (`API 36`), and Onboarding starts on card 1 of 3.
- Swipe through all 3 cards (`Control your old phone from here`, `Prepare the old phone first`, `Only the permissions you need`).
- Verify `Allow notifications` is optional and `ACCESS_LOCAL_NETWORK` is **not** requested on API <= 36 (`FUN-13`).
- Tap `Skip` (or `Get started` on card 3): confirm transition to **Old phones** (`Devices`) empty state with `Add old phone` CTA; relaunch app and confirm Onboarding is skipped.
- Open **Settings -> View introduction again** and confirm Onboarding reopens cleanly.

## 2. Pairing Wizard (`Add old phone`)
- Tap `Add old phone` from Devices.
- **QR pairing**: Confirm `Step 1 of 3` -> `Step 2 of 3`, QR matrix renders cleanly with high contrast, and scanning with the old phone (`Developer options -> Wireless debugging -> Pair device with QR code`) advances automatically to `Prepare check`.
- **6-digit code pairing**: Switch to `Pairing code`, confirm `FLAG_SECURE` prevents screenshots/recents preview while entering the code, submit empty/invalid port/short code to confirm inline validation errors, then pair with valid IP, port, and 6-digit code.
- **Wrong pairing code / network errors**: Enter an incorrect 6-digit code and confirm `ErrorPanel` renders plain-language message, single `Retry` fix button, `Details` expander, and redacted `Copy diagnostics`.
- **USB cable (OTG)**: Plug in a USB OTG cable to an old phone and verify `CableDetected -> Authorising (Viewer USB permission / Old phone debugging prompt) -> Ready` transitions, plus `nonAdbUsbAttached` guidance when USB debugging is off.

## 3. Prepare Check & Device Details
- Verify `Prepare check` executes all 5 `PrepareStepId` items live as `ChecklistRow`s.
- With one or more unresolved steps (e.g. `GRANT_WRITE_SECURE_SETTINGS` on an OEM ROM), confirm `NeedsAction` row expands fix guidance, `Open old-phone instructions` opens the plain-language modal, and `Continue` lands on `Device details` with unresolved steps still surfaced on the `DeviceCard` and details banner.
- On `Device details`: verify `StatusChip`, method (`Wi-Fi` / `USB cable`), last session, authorisation age, Host app version, `Connect`, `Wake`, `Edit name`, `Unlock helper`, and `Forget device` (with confirmation warning).

## 4. Responsive Layouts, Accessibility & TalkBack
- **Phone (`360 dp`–`412 dp` Compact)** & **200% font scale**: Confirm no text clipping, >= `48 dp` touch targets, and bottom `NavigationBar` (`Devices`, `Guide`, `Settings`) hidden on wizard/detail sub-routes.
- **Tablet / Foldable (`Expanded >= 840 dp`)**: Confirm `NavigationRail` on the start edge and side-by-side list-detail (`Devices` list + `DeviceDetails` panel) with immediate selection updates.
- **TalkBack & Accessibility Scanner**: Walk through Onboarding, Devices, Add old phone, Prepare check, and Device details with TalkBack and Accessibility Scanner; confirm `StepIndicator` announces `"Step X of Y"`, `StatusChip` announces status text, and `ErrorPanel` announces via polite live region.
