# Fastlane / F-Droid Distribution Metadata

VeloCast builds two separate Android application packages from one Gradle repository:

- **`com.mastersoft.velocast` (VeloCast Viewer)** — `fastlane/metadata/android/` (root Fastlane layout)
- **`com.mastersoft.velocast.host` (VeloCast Host)** — `app-host/fastlane/metadata/android/` (per-subproject Fastlane layout)

Both `:app-viewer` and `:app-host` disable Play dependency metadata (`dependenciesInfo { includeInApk = false; includeInBundle = false }`), enable R8 + resource shrinking, derive `versionCode`/`versionName` from `v*` git tags (`gradle/release-versioning.gradle.kts`), and are verified for reproducible builds via `tools/release/check-reproducible.sh`.
