#!/usr/bin/env bash
set -euo pipefail

# Upload the shared personal release keystore as GitHub Actions secrets.
# The keystore itself is never generated or stored in this repository: it lives
# in ~/.local/share/android-keys and is backed up in Bitwarden.

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"
KEY_ALIAS="kael"
KEY_DIR="${HOME}/.local/share/android-keys"
KEYSTORE_FILE="${KEY_DIR}/kael-release.p12"
BASE64_FILE="${KEY_DIR}/kael-release.base64"

[[ -f "$KEYSTORE_FILE" ]] || {
  echo "ERROR: shared keystore not found at $KEYSTORE_FILE" >&2
  echo "Restore it from the Bitwarden note 'kael · android release key (universal)'." >&2
  exit 1
}

command -v gh >/dev/null 2>&1 || { echo "ERROR: GitHub CLI is required." >&2; exit 1; }
gh auth status >/dev/null 2>&1 || { echo "ERROR: GitHub CLI is not authenticated." >&2; exit 1; }

read -r -s -p "Keystore password: " STORE_PASSWORD
echo
[[ -n "$STORE_PASSWORD" ]] || { echo "ERROR: password cannot be empty." >&2; exit 1; }

command -v keytool >/dev/null 2>&1 || { echo "ERROR: keytool is not installed (install a JDK first)." >&2; exit 1; }
keytool -list -keystore "$KEYSTORE_FILE" -storetype PKCS12 -storepass "$STORE_PASSWORD" >/dev/null || {
  echo "ERROR: wrong keystore password." >&2
  exit 1
}

umask 077
base64 < "$KEYSTORE_FILE" | tr -d '\n' > "$BASE64_FILE"

gh secret set ANDROID_KEYSTORE_BASE64 < "$BASE64_FILE"
printf %s "$STORE_PASSWORD" | gh secret set ANDROID_KEYSTORE_PASSWORD
printf %s "$KEY_ALIAS" | gh secret set ANDROID_KEY_ALIAS
printf %s "$STORE_PASSWORD" | gh secret set ANDROID_KEY_PASSWORD

echo "GitHub Actions signing secrets configured (alias: $KEY_ALIAS)."
unset STORE_PASSWORD
