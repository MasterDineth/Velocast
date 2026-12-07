# VeloCast Privacy Policy

VeloCast (**VeloCast** `com.mastersoft.velocast` and **VeloCast Host** `com.mastersoft.velocast.host`) is local-only, open-source software. We do not operate servers, collect analytics, or receive any user data.

---

## 1. Data That Never Leaves Your Devices

- **Zero analytics, crash reporting, or telemetry**: Neither app includes any analytics SDK, ad SDK, crash-upload service, or tracking identifier.
- **Zero cloud accounts or relays**: All communication travels directly between your viewer phone and your old phone over your local Wi-Fi network or a direct USB OTG cable.
- **Zero cloud backups**: Both apps set `android:allowBackup="false"` and exclude credentials in `@xml/backup_rules` and `@xml/data_extraction_rules`.

---

## 2. Exact On-Device Storage Inventory

### VeloCast (Viewer — `com.mastersoft.velocast`)
Stored strictly inside private app storage (`Context.noBackupFilesDir` and app `SharedPreferences`):
- **Paired device records (`devices.vcd`)**: Device ID, user-chosen display name, model string, last LAN address/port, launch method, and `AndroidKeyStore`-encrypted `PAIRING_SECRET` (`AES/GCM/NoPadding`).
- **ADB TLS identity (`AndroidKeyStore`)**: Locally generated RSA-2048 key pair and self-signed X.509 certificate used only to authenticate with your old phone's ADB daemon.
- **Optional Unlock helper PIN**: Stored only if you explicitly acknowledge the security warning and enter a PIN; encrypted under `noBackupFilesDir` via `AndroidKeyStore` (with optional `RequireUserAuthentication` biometric/lock gating). Never logged or shown in screenshots.
- **Viewer preferences**: Onboarding state, auto-connect toggle, keep-awake toggle, stream quality preset, HUD preferences, opt-in host-to-viewer clipboard sync toggle (`false` by default), and diagnostics IP-redaction toggle.
- **Screenshots** *(user-initiated only)*: Saved to `Pictures/VeloCast` via `MediaStore` (API 29+) or external Pictures directory (API 26–28) only when you tap **Screenshot** in the Mirror Toolbox.

### VeloCast Host (Old Phone — `com.mastersoft.velocast.host`)
Stored strictly inside private app storage:
- **Pairing secret (`pairing_secret.vck`)**: Stored in `noBackupFilesDir` encrypted with `AndroidKeyStore` (`AES/GCM/NoPadding`), or in `/data/adb/velocast` (`0700`/`0600`) only when optional Magisk root boot auto-start is enabled.
- **Direct-Boot readiness status**: Stored in Device-Encrypted storage (`createDeviceProtectedStorageContext()`) containing only boot-recovery phase/timestamps and non-sensitive readiness flags—never secrets or PINs.
- **Protected screen**: `HostMainActivity` sets `FLAG_SECURE` so the Host UI is excluded from screenshots and task-switcher previews.

---

## 3. Local Network & Peer Traffic

- **Discovery**: Uses Android `NsdManager` (mDNS) on your local Wi-Fi subnet for `_adb-tls-pairing._tcp`, `_adb-tls-connect._tcp`, and `_velocast._tcp`.
- **Encrypted mirror stream (`VLC2`)**: Every frame, touch event, key event, and opt-in clipboard message is authenticated via `HKDF-SHA256` / `HMAC-SHA256` and encrypted with `AES-256-GCM` over TCP (`27183`) or `ADB_TUNNEL` (`127.0.0.1` forwarded over USB OTG).
- **Clipboard sync**: Viewer-to-host paste occurs only when you send text/paste; host-to-viewer clipboard sync is **off by default** and must be explicitly enabled in Viewer **Settings**.
- **Diagnostics**: `DiagnosticsRingBuffer` and exported reports scrub secrets, keys, and PINs via `SecretRedactor` (and optionally replace IP addresses with `<ip-redacted>`). Reports are exported only when you tap **Copy** or **Share**.

---

## 4. Permissions Explained

### VeloCast (Viewer)
| Permission | Why it is requested |
| --- | --- |
| `INTERNET`, `ACCESS_NETWORK_STATE` | Local Wi-Fi / loopback TCP mirroring and ADB wireless pairing/connect |
| `POST_NOTIFICATIONS` | Optional connection status / reconnect notification |
| `WRITE_EXTERNAL_STORAGE` (`maxSdkVersion="28"`) | Saving user-triggered mirror screenshots on Android 8–9 only |

### VeloCast Host (Old Phone)
| Permission | Why it is requested |
| --- | --- |
| `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `CHANGE_NETWORK_STATE` | Local network readiness checks, mDNS advertising (`_velocast._tcp`), and Wi-Fi state observation |
| `WAKE_LOCK`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE` | `KeepAliveService` holding Wi-Fi low-latency / wake locks while plugged in or actively mirroring |
| `POST_NOTIFICATIONS` | Persistent standby status and setting-regression alerts |
| `RECEIVE_BOOT_COMPLETED` | `BootReceiver` restoring debugging readiness after reboot |
| `WRITE_SECURE_SETTINGS` *(granted optionally via ADB)* | Restoring `adb_enabled` / `adb_wifi_enabled` / `stay_on_while_plugged_in` after reboot |

---

## 5. Deleting Your Data

- **Viewer**: Open **Settings -> Paired phones -> Revoke** to disconnect and erase a phone's credentials and Unlock PIN, or uninstall the app.
- **Host**: Open **Advanced -> Reset** to erase pairing keys, clear logs/preferences, and stop keep-alive (and remove `/data/adb/velocast` + Magisk boot script if root mode was used), or uninstall the app.
