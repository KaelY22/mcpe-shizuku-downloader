# MCPE Installer

Personal Android app to browse Minecraft Bedrock versions, pick one of its nine variants, download the APK and manage the installation.

## What it includes

- Release/Beta catalog fetched from MCPeLife, plus manual search (`release 26.70`, `beta 27.0.20`, `r:26.70` or `b:27.0.20`).
- Selection of the nine available variants.
- Foreground downloads with notification, retries, pause and resume through partial files.
- Download queue and history persisted in SQLite.
- Local event and error log, kept between runs.
- Direct installation with Shizuku or opening the Android system installer.
- Settings and cache cleanup.

The app keeps the identifier `com.nixsys.mcpeinstaller` to preserve the package identity.

## Build requirements

- JDK 17.
- Gradle 8.9.
- Android SDK Platform 35 and Build Tools 35.0.0.

The GitHub Actions workflow installs Gradle 8.9 and the Android SDK automatically; it does not need a `gradlew` committed to the repository.

## Release Signing

The private key is not stored in the repository. This app uses the **personal universal keystore** (same key for all of Kael's APKs):

- File: `~/.local/share/android-keys/kael-release.p12` (PKCS#12, RSA 3072, alias `kael`).
- Backup: Bitwarden note `kael · android release key (universal)`.

To connect signing with the repository:

```bash
bash scripts/setup-signing.sh
```

The script asks for the keystore password, validates it and uploads these Actions secrets:

- `ANDROID_KEYSTORE_BASE64`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

Without GitHub CLI, create the same four secrets manually in the repository's `Settings → Secrets and variables → Actions`.

After configuring the secrets, pushing to `main` runs the `.github/workflows/build.yml` workflow, builds `assembleRelease`, verifies the signature with `apksigner` and publishes the APK as an artifact and as a GitHub Release using the `versionName` from `app/build.gradle.kts` (for example, `v1.0.0`).

To build locally, export the signing variables and run:

```bash
export RELEASE_STORE_FILE="$HOME/.local/share/android-keys/kael-release.p12"
export RELEASE_STORE_PASSWORD='tu-contraseña'
export RELEASE_KEY_ALIAS='kael'
export RELEASE_KEY_PASSWORD='tu-contraseña'
bash scripts/build-release.sh
```

## Publishing changes

From the repository root:

```bash
bash scripts/publish.sh
```

The script stages the changes, creates a commit and pushes to `origin/main`. You can also pass a branch and a message:

```bash
bash scripts/publish.sh main "Actualiza MCPE Installer"
```

Release publishing will only work once the four signing secrets are configured. Do not upload `.jks`, `.keystore`, `*.p12` files, passwords or the keystore Base64 file.

## Future updates

For every update, bump `versionCode` and `versionName` in `app/build.gradle.kts`. The workflow automatically takes `versionName` to name the APK and create or update the corresponding tag. Do not generate a new keystore to update the app.

## Note on the first Release install

The original development APK and this Release APK do not necessarily share the same signature. Android may refuse to install Release on top of the debug version. If a signature error appears, uninstall the previous debug version before installing Release; this deletes that installation's local data.
