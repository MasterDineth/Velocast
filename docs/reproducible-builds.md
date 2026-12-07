# Reproducible Builds

VeloCast configures `:server-core:assembleDexJar`, `:app-viewer:assembleRelease`, and `:app-host:assembleRelease` for deterministic, verifiable builds:

## What Is Deterministic

- **Normalized dex jar (`velocast-server.jar`)**: `server-core/build.gradle.kts` (`assembleDexJar`) sorts runtime artifacts before passing them to R8 (`--release --dex --min-api 30`) and rewrites the resulting ZIP entries in sorted order with a fixed `1980-01-01T00:00:00` DOS local timestamp.
- **No Play dependency metadata**: `:app-viewer` and `:app-host` set `dependenciesInfo { includeInApk = false; includeInBundle = false }`.
- **Deterministic git-tag versioning**: `gradle/release-versioning.gradle.kts` computes `versionCode` and `versionName` exclusively from the `v*` git tag (or `-Pvelocast.versionTag`).
- **Automated double-build verification**:
  - `./tools/release/check-reproducible.sh` (Linux/macOS/CI) and `tools/release/check-reproducible.ps1` (Windows) clean release outputs and run two `--rerun-tasks --no-build-cache` builds, comparing SHA-256 digests of `velocast-server.jar`, `:app-viewer` release APK, and `:app-host` release APK.

## Known Non-Reproducible Inputs / Caveats

1. **APK signing differences**:
   - Unsigned release APKs (`app-viewer-release-unsigned.apk`, `app-host-release-unsigned.apk`) are bit-for-bit identical across clean builds.
   - If signed with an ECDSA key (non-deterministic `k` in some JCA/apksigner providers) or if APK Signature Scheme v1 (JAR signing, which embeds per-build timestamps in `META-INF/*.SF`/`RSA`) is enabled by a downstream re-signer, signatures differ unless `SOURCE_DATE_EPOCH` / deterministic RSA-PKCS#1 v1.5 signing is used. GitHub Release signing uses RSA-2048 (`apksigner` v2/v3), while F-Droid verifies unsigned build outputs against upstream tags.
2. **Toolchain / OS pinning**:
   - Bit-for-bit parity requires matching JDK major/minor toolchain (`JDK 17`), Android SDK `build-tools` (`36.0.0`), `compileSdk` (`36`), and AGP/R8 version (`gradle/libs.versions.toml`). Cross-OS comparisons (Windows vs Linux) may differ if line endings or `build-tools` patch revisions differ; CI pins `ubuntu-latest` + Temurin JDK 17.
3. **SBOM (`velocast-<version>-sbom.cdx.json`)**:
   - `tools/release/generate_sbom.py` sorts components and omits wall-clock timestamps so the CycloneDX 1.5 JSON output is deterministic for a given tag and dependency graph.
