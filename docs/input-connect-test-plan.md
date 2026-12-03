# Input, Clipboard Sync, Auto-Connect & Reconnect Test Plan (`S11B`)

Status: **Confirm on device** — automated JVM unit tests cover keystroke mapping, clipboard routing, redaction, coordinator auto-connect/chooser/reconnect, and launch-intent wiring; physical device verification is required for real `KeyCharacterMap`, Samsung One UI clipboard, Quick Settings tile, App Shortcuts, and live Wi-Fi drop recovery.

## Manual Device Scenarios

### `M-S11B-01`: ASCII & shifted text input (`RQ-08`, `R7`)
1. Pair and connect the viewer to a prepared old phone; open any text field (Notes, Messages, or lock screen password/search field).
2. Send an ASCII string containing lowercase, uppercase, digits, and shifted punctuation (`Hello, World! @#\$% 123_+-={}[]|:"<>?~`).
3. **Expected**:
   - Server logs show `route=ASCII_KEY_EVENTS` with character count only; typed text never appears in `logcat` or diagnostics.
   - All characters including shifted symbols appear accurately on the old phone via `KeyCharacterMap.VIRTUAL_KEYBOARD` key events; the old phone's clipboard is untouched.

### `M-S11B-02`: Mixed Unicode text input via clipboard paste (`RQ-08`, `R7`)
1. With the cursor in an editable field on the old phone, send the mixed Unicode string `Hello café 日本語 🌍`.
2. **Expected**:
   - Server detects non-ASCII characters, writes the string to the old phone's clipboard as `com.android.shell` (`FakeContext`), and injects `KEYCODE_PASTE`.
   - The full Unicode string (including accents, CJK, and emoji) is pasted into the target field; server logs contain no clipboard/text content.
   - **Samsung One UI check**: Repeat on a Samsung One UI phone (Android 11–14+) and verify whether `IClipboard` 6-arg `boolean userOperate` signature (`PKG_TAG_USER_DEVICE_USEROP` / `PKG_TAG_USER_USEROP`) succeeds, whether `KEYCODE_PASTE` pastes from `IClipboard` even if Samsung Keyboard's `SemClipboardManager` history tray is enabled, and whether `addPrimaryClipChangedListener` fires or falls back to heartbeat polling.

### `M-S11B-03`: Bidirectional clipboard sync & privacy (`S11B`, `R7`)
1. Copy a secret token on the viewer phone and trigger Paste in the viewer while host-to-viewer sync is at its default (`OFF`).
2. **Expected**: Token is sent over the AEAD-encrypted session (`CLIPBOARD(paste=true)`), pasted on the old phone, and does not echo back.
3. Copy a new string on the old phone while host-to-viewer sync is `OFF`: viewer clipboard remains unchanged.
4. Enable host-to-viewer clipboard sync (opt-in), copy a new string on the old phone, and confirm it arrives on the viewer clipboard without appearing in `logcat`, `DiagnosticsRingBuffer`, or `ControlCommand.toString()`.

### `M-S11B-04`: Auto-connect, multi-device chooser, shortcuts, QS tile & notification (`RQ-01`, `RQ-12`, `R9`)
1. With 1 paired phone saved, launch the viewer from the app launcher, from the static App Shortcut (`Connect to last device`), and from the VeloCast Quick Settings tile: confirm `ConnectionCoordinator` connects directly and keeps the session alive across screen rotation / configuration changes.
2. Pair a second old phone so 2 devices are saved:
   - With both `READY`, launch normally: verify `ChoosingDevice` lists both with `READY` status (`R9`).
   - Make only 1 device `READY` (mark the other offline/no address) and launch: verify auto-connect picks the only `READY` phone.
   - Launch via the App Shortcut / QS tile with `preferLastUsed`: verify the last-used device connects.
3. While connected, pull down the notification shade and tap **Disconnect**: verify `BYE` is sent, the session stops cleanly, and no reconnect attempts occur.

### `M-S11B-05`: Kill Wi-Fi reconnect & clean user Disconnect (`RQ-06`, `R2`)
1. Connect to the old phone and start streaming.
2. Disable Wi-Fi on the old phone (or viewer) for ~10 s, then re-enable Wi-Fi.
3. **Expected**:
   - `ConnectionCoordinator` / `SessionEngine` enters `Reconnecting`, updates the notification with **Retry now** and **Disconnect** actions, and resumes streaming automatically once Wi-Fi returns.
4. Disable Wi-Fi again so `Reconnecting` starts, tap **Disconnect** in the notification (or UI), then re-enable Wi-Fi.
5. **Expected**: Session stays `Idle` and makes zero further reconnect attempts.
