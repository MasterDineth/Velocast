# Security Policy

## Supported Versions

| Version / Branch | Supported | Notes |
| --- | --- | --- |
| `v2.1.x` / `main` | Yes | Protocol v2 (`VLC2`) with mandatory `HKDF-SHA256` auth and `AES-256-GCM` framing |
| `pre-hardening` / v1.x | No | Legacy unauthenticated protocol removed |

---

## Security Architecture Summary

VeloCast is designed for rescue access without exposing the host to untrusted devices on a shared LAN:

- **Authentication before input or media**: Every TCP or ADB-tunnel session executes `HELLO` / `SERVER_HELLO` / `AUTH_PROOF` (`HMAC-SHA256` with `HKDF-SHA256` session keys over `SHA-256(transcript)`, verified via `ConstantTime.equals`) before any video frame or input event is accepted (`SessionGuard`).
- **Mandatory AEAD transport**: `Features.SECURE_CHANNEL` (`AES-256-GCM`, directional keys, 96-bit counters, automatic key rotation) is required on all connections.
- **No secret logging or argv leaks**: Secrets (`PAIRING_SECRET` / `SESSION_SECRET`) and Unlock PINs are passed via `--secret-from-stdin` or Binder RAM (never argv) and scrubbed from logs and diagnostics by `SecretRedactor`.
- **On-device Keystore protection**: Credentials and optional Unlock PINs reside in `noBackupFilesDir` encrypted with `AndroidKeyStore` (`AES/GCM/NoPadding`), with `allowBackup="false"`.
- **Physical-access scope**: One-time Prepare intentionally grants debugging access to the paired viewer; revoking a viewer in **Settings** (Viewer) or **Advanced** (Host) invalidates its credentials immediately.

Full cryptographic and threat-model details are documented in [docs/security.md](docs/security.md).

---

## Reporting a Vulnerability

**Please do not open a public GitHub issue, pull request, or discussion for security vulnerabilities.**

### Disclosure Process

1. **Private report**: Submit a report via GitHub **Security Advisories** (*Security* tab -> *Report a vulnerability*) or contact the repository maintainer privately.
2. **Include details**:
   - Affected app/module (`:protocol`, `:server-core`, `:client-core`, `:launcher-*`, `:app-viewer`, `:app-host`) and version/tag.
   - Description of the vulnerability and potential impact.
   - Minimal reproduction steps or proof of concept.
3. **Response & timeline**:
   - **Acknowledgement**: Within 3 business days.
   - **Triage & fix coordination**: We will confirm severity, develop and verify a regression test + fix privately, and coordinate a release advisory.
   - **Public disclosure**: Only after a patched release is published (or after an agreed 90-day coordination window if no fix is released).
