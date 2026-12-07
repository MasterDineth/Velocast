#!/usr/bin/env bash
set -euo pipefail

# Always verify unsigned APKs so non-deterministic ECDSA signatures never cause false mismatches.
unset VELOCAST_KEYSTORE_PATH VELOCAST_KEYSTORE_PASSWORD VELOCAST_KEY_ALIAS VELOCAST_KEY_PASSWORD

# Verifies reproducible release builds by building twice and comparing SHA-256 hashes.
# Usage: ./tools/release/check-reproducible.sh [--version-tag v2.1.0]

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$REPO_ROOT"

EXTRA_ARGS=()
if [[ "${1:-}" == "--version-tag" && -n "${2:-}" ]]; then
  EXTRA_ARGS+=("-Pvelocast.versionTag=$2")
fi

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

hash_file() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | awk '{print $1}'
  else
    shasum -a 256 "$1" | awk '{print $1}'
  fi
}

find_release_apk() {
  local dir="$1"
  find "$dir" -maxdepth 1 -type f -name "*.apk" | sort | head -n 1
}

build_once() {
  local label="$1"
  local out_dir="$TMP_DIR/$label"
  mkdir -p "$out_dir"

  rm -rf \
    server-core/build/outputs/dex \
    server-core/build/tmp/assembleDexJar \
    app-viewer/build/outputs/apk/release \
    app-host/build/outputs/apk/release

  ./gradlew :server-core:assembleDexJar :app-viewer:assembleRelease :app-host:assembleRelease \
    --rerun-tasks --no-build-cache --console=plain "${EXTRA_ARGS[@]}"

  cp server-core/build/outputs/dex/velocast-server.jar "$out_dir/velocast-server.jar"
  local viewer_apk
  viewer_apk="$(find_release_apk app-viewer/build/outputs/apk/release)"
  local host_apk
  host_apk="$(find_release_apk app-host/build/outputs/apk/release)"
  cp "$viewer_apk" "$out_dir/$(basename "$viewer_apk")"
  cp "$host_apk" "$out_dir/$(basename "$host_apk")"
}

echo "==> Reproducible build pass 1..."
build_once "build1"
echo "==> Reproducible build pass 2..."
build_once "build2"

MISMATCH=0
for f in "$TMP_DIR/build1"/*; do
  name="$(basename "$f")"
  h1="$(hash_file "$TMP_DIR/build1/$name")"
  h2="$(hash_file "$TMP_DIR/build2/$name")"
  echo "  $name:"
  echo "    pass1: $h1"
  echo "    pass2: $h2"
  if [[ "$h1" != "$h2" ]]; then
    echo "    MISMATCH!" >&2
    MISMATCH=1
  else
    echo "    MATCH"
  fi
done

if [[ "$MISMATCH" -ne 0 ]]; then
  echo "Reproducible build check failed: one or more artefacts differed." >&2
  exit 1
fi

echo "==> All checked release artefacts are bit-for-bit reproducible."
