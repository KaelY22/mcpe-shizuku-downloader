#!/usr/bin/env bash
set -euo pipefail

# Generate a private Android release keystore outside the repository and
# optionally upload its values as GitHub Actions secrets using GitHub CLI.

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"
KEY_ALIAS="mcpe-installer"
KEY_DIR="${HOME}/.local/share/mcpe-installer"
KEYSTORE_FILE="${KEY_DIR}/release-key.p12"

command -v keytool >/dev/null 2>&1 || { echo "ERROR: keytool is not installed (install a JDK first)." >&2; exit 1; }
mkdir -p "$KEY_DIR"
chmod 700 "$KEY_DIR"
umask 077

if [[ -e "$KEYSTORE_FILE" ]]; then
  echo "A keystore already exists at: $KEYSTORE_FILE"
  read -r -p "Replace it? [y/N] " replace
  [[ "$replace" == "y" || "$replace" == "Y" ]] || { echo "Cancelled."; exit 0; }
fi

read -r -s -p "Keystore password (PKCS12 uses the same password for the key): " STORE_PASSWORD
echo
[[ -n "$STORE_PASSWORD" ]] || { echo "ERROR: password cannot be empty." >&2; exit 1; }
if (( ${#STORE_PASSWORD} < 6 )); then
  echo "ERROR: Java keystore passwords must contain at least 6 characters; 1234 will be rejected. Use 123456 or longer." >&2
  exit 1
fi
KEY_PASSWORD="$STORE_PASSWORD"

TEMP_KEYSTORE="${KEYSTORE_FILE}.tmp.$$"
trap 'rm -f "$TEMP_KEYSTORE"' EXIT
keytool -genkeypair -v \
  -keystore "$TEMP_KEYSTORE" \
  -storetype PKCS12 \
  -alias "$KEY_ALIAS" \
  -keyalg RSA -keysize 3072 -validity 10000 \
  -storepass "$STORE_PASSWORD" -keypass "$KEY_PASSWORD" \
  -dname "CN=MCPE Installer, OU=Personal, O=Local App, C=MX"
chmod 600 "$TEMP_KEYSTORE"
mv -f "$TEMP_KEYSTORE" "$KEYSTORE_FILE"

BASE64_FILE="${KEY_DIR}/release-keystore.base64"
base64 < "$KEYSTORE_FILE" | tr -d '\n' > "$BASE64_FILE"
chmod 600 "$BASE64_FILE"

echo
echo "Keystore created: $KEYSTORE_FILE"
echo "Keep this file backed up. Losing it means you cannot publish updates over an APK signed with it."
echo "Do not commit the keystore or the base64 file."

if command -v gh >/dev/null 2>&1 && gh auth status >/dev/null 2>&1; then
  read -r -p "Upload signing details as GitHub Actions secrets for the current repository? [y/N] " upload
  if [[ "$upload" == "y" || "$upload" == "Y" ]]; then
    gh secret set ANDROID_KEYSTORE_BASE64 < "$BASE64_FILE"
    printf %s "$STORE_PASSWORD" | gh secret set ANDROID_KEYSTORE_PASSWORD
    printf %s "$KEY_ALIAS" | gh secret set ANDROID_KEY_ALIAS
    printf %s "$KEY_PASSWORD" | gh secret set ANDROID_KEY_PASSWORD
    echo "GitHub Actions signing secrets configured."
  else
    echo "Skipped GitHub secrets. You can upload them later from Settings > Secrets and variables > Actions."
  fi
else
  echo "GitHub CLI is not authenticated. Configure these repository Actions secrets manually:"
  echo "  ANDROID_KEYSTORE_BASE64 (contents of $BASE64_FILE)"
  echo "  ANDROID_KEYSTORE_PASSWORD"
  echo "  ANDROID_KEY_ALIAS ($KEY_ALIAS)"
  echo "  ANDROID_KEY_PASSWORD"
fi

unset STORE_PASSWORD KEY_PASSWORD
