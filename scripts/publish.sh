#!/usr/bin/env bash
set -euo pipefail

BRANCH="${1:-main}"
MESSAGE="${2:-Prepare MCPE Installer 1.0.0 release}"

command -v git >/dev/null 2>&1 || { echo "ERROR: git is not installed." >&2; exit 1; }
git rev-parse --show-toplevel >/dev/null 2>&1 || { echo "ERROR: run this script inside the project repository." >&2; exit 1; }

git add -A
if git diff --cached --quiet; then
  echo "No staged changes to commit."
else
  git commit -m "$MESSAGE"
fi

git push origin "$BRANCH"
echo
echo "Pushed to origin/$BRANCH. The Release workflow should now start in GitHub Actions."
echo "Check the Actions tab for build and APK-signature verification results."
