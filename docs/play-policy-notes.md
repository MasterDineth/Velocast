# Google Play Policy Review Notes (Out of Scope for S17)

Google Play distribution is **out of scope** for VeloCast v2.1.0 (distribution targets GitHub Releases and F-Droid-style repositories). If Google Play publication is ever reconsidered in the future, the following policy areas require formal review and potential architectural or declaration changes:

---

## 1. Accessibility (`AccessibilityService`)
- **Current status**: VeloCast **does not declare or use `AccessibilityService`** on either `:app-viewer` or `:app-host` (remote input injection runs via ADB/Shizuku shell `InputManager` in `:server-core`, never via accessibility APIs).
- **Review needed if Play targeted**:
  - Confirm `AccessibilityService` remains absent; if ever added as a fallback, it would require Google Play's strict `AccessibilityService` declaration and would likely be rejected for non-disability remote control.
  - Viewer and Host UI accessibility (TalkBack labels, 48 dp touch targets, contrast) is already verified in `:designsystem`, `:app-viewer`, and `:app-host`.

## 2. Foreground Service Types (`FOREGROUND_SERVICE_CONNECTED_DEVICE`)
- **Current status**: `:app-host` declares `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_CONNECTED_DEVICE` for `KeepAliveService` (`android:foregroundServiceType="connectedDevice"`).
- **Review needed if Play targeted**:
  - Play Console requires a Foreground Service declaration form with an in-app video demonstrating `connectedDevice` usage (Bluetooth, USB, NFC, or local connected-device link) and why user-visible notification is active.
  - Verify `KeepAliveService` stops/releases wake locks promptly when unplugged and idle (already implemented in `KeepAliveController`).

## 3. Local Network Permission (`ACCESS_LOCAL_NETWORK` / NSD)
- **Current status**: Both apps use `NsdManager` and local-subnet TCP (`27183`, `_adb-tls-*`, `_velocast._tcp`). `LocalNetworkPermissionGate` (`FUN-13`) currently avoids requesting `ACCESS_LOCAL_NETWORK` while `targetSdk = 36`.
- **Review needed if Play targeted**:
  - When `targetSdk` is raised to `37` (mandatory on Play in future annual targetSdk cycles), Play and Android 17 require clear user-facing rationale before prompting for `ACCESS_LOCAL_NETWORK` (see [docs/targeting-37.md](targeting-37.md)).

## 4. Device Access, Self-Debugging & Privileged APIs
- **Current status**:
  - `:app-host` declares `WRITE_SECURE_SETTINGS` (`tools:ignore="ProtectedPermissions"`), `BootReceiver` (`LOCKED_BOOT_COMPLETED` / `BOOT_COMPLETED`), `ShizukuProvider` (`INTERACT_ACROSS_USERS_FULL`), `<queries>` for `moe.shizuku.privileged.api`, and optional `libsu` root execution (`:launcher-root`).
  - `:app-viewer` includes an ADB client (`:launcher-adb`), USB Host access (`android.hardware.usb`), and embeds `velocast-server.jar` (`:server-core`, which invokes hidden Android APIs via reflection and `HiddenApiBypass`) in `assets/`.
- **High-risk Play policy blockers**:
  - **Executable code / binary assets**: Embedding `velocast-server.jar` (a DEX jar pushed and run via `app_process`) and invoking non-SDK hidden APIs can violate Play's *Malicious Behavior / Device and Network Abuse* or *Restricted / Non-SDK API* checks.
  - **ADB / Shizuku / Root features**: Self-ADB and root/Magisk boot script installation (`service.d`) are typically incompatible with Play Store policies unless stripped into a separate Play-flavoured build without `velocast-server.jar` / `WRITE_SECURE_SETTINGS` / `:launcher-root` / `:launcher-shizuku`.
  - **MediaStore / Storage**: `:app-viewer` already limits `WRITE_EXTERNAL_STORAGE` to `maxSdkVersion="28"` and uses scoped `MediaStore` on API 29+, which complies with Play storage rules.
