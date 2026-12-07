# VeloCast Security Verification Tools

These scripts verify VeloCast's network-facing security guarantees against either the automated JVM/loopback test suite or a live device under your direct ownership and authorization.

> **Important:** Run live network probes and port scans only against devices and networks you own or are explicitly authorized to test.

## Automated Gradle Security Tests

```bash
./gradlew :protocol:test :integration-tests:testDebugUnitTest --tests "*SecuritySuiteTest*" --console=plain
```

Covers:
- Unauthenticated silent connects, pre-auth control injection, and wrong-secret `AUTH_PROOF` rejection (zero data leaked, active session unaffected).
- Parser and control-channel fuzzing (1M+ `FuzzTest` + targeted adversarial vectors for malformed lengths, pointer IDs outside `0..31`, huge/non-finite `CONFIG_STREAM` values, and unknown/wrong-direction types).
- Encrypted AEAD frame replay and reordering detection in both `S2C` and `C2S` directions.
- Loopback TCP port scanning during idle and active streaming sessions.

## Live Device Security Probe

Run against a device running `com.mastersoft.velocast.server.Main` (during idle AND during an active streaming session):

```bash
# Linux / macOS / Git Bash
./tools/security/security-check.sh --host <phone-ip> --port 27183 --mode all

# Windows PowerShell
.\tools\security\security-check.ps1 -Host <phone-ip> -Port 27183 -Mode all
```

Pass `--run-gradle` (`-RunGradle` in PowerShell) to run the Gradle security suites first.
