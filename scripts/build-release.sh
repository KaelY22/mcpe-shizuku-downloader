#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

for variable in RELEASE_STORE_FILE RELEASE_STORE_PASSWORD RELEASE_KEY_ALIAS RELEASE_KEY_PASSWORD; do
  if [[ -z "${!variable:-}" ]]; then
    echo "ERROR: $variable is not set. Run scripts/setup-signing.sh and configure signing first." >&2
    exit 1
  fi
done

command -v gradle >/dev/null 2>&1 || { echo "ERROR: Gradle 8.9 is required (install it or use GitHub Actions)." >&2; exit 1; }
gradle --no-daemon clean assembleRelease
APK="app/build/outputs/apk/release/app-release.apk"
test -s "$APK"
echo "Release APK created: $ROOT/$APK"
