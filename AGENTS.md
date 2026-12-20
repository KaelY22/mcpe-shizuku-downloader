# MCPE Installer

**Personal** Android app (Kael) to download and install Minecraft Bedrock from mcpelife.com. Fixed package `com.nixsys.mcpeinstaller` (do not change it: it breaks updates).

## Stack

- Kotlin + **XML layouts + ViewBinding** (NO Compose, do not migrate). Material 3, AppCompat.
- minSdk 26 · target/compile 35 · JDK 17 · Gradle 8.9 (no `gradlew` in the repo, CI provides it).
- Persistence: hand-rolled `SQLiteOpenHelper` (`DownloadRepository`) + `SharedPreferences` (`AppSettings`).
- No DI, no Room, no Retrofit: HTTP with `HttpURLConnection`, coroutines + `StateFlow`.
- Shizuku 13.1.5 (`api` + `provider`) as the privileged installation method.

## Architecture

| File | Role |
|---|---|
| `ui/MainActivity.kt` | Release/beta catalog, manual search, 9-variant dialog, download panel |
| `ui/DownloadsActivity.kt` | Queue + history; inflates `item_download_card.xml` with ViewBinding (no RecyclerView, because it lives inside a `NestedScrollView`) |
| `ui/SettingsActivity.kt` | Installation method, Shizuku, battery, cache |
| `ui/LogsActivity.kt` · `data/AppLog.kt` | Text log in `filesDir/logs`, rotates at 1 MB |
| `ui/VariantPresentation.kt` | Human names/descriptions for the variants + search parsing |
| `ui/VariantAdapter.kt` | RecyclerView of the variant dialog |
| `ui/AndroidInstallActivity.kt` | Requests "unknown sources" and opens the system installer |
| `service/DownloadForegroundService.kt` | Queue, download, notification, installation. Static `StateFlow` = source for the UI |
| `data/McpeScraper.kt` | mcpelife scraping + HTTP download with `Range` (resume) |
| `data/DownloadRepository.kt` | SQLite: `queued/downloading/paused/completed/failed/cancelled/installer_opened` |
| `data/AppSettings.kt` | Prefs, APK cache dir (`cacheDir/apks`), byte formatting |
| `data/ApkInstaller.kt` | Android installer Intent via FileProvider |
| `shizuku/ShizukuInstaller.kt` | `pm install -r -d -S <size>` through a Shizuku remote process |

Flow: Main → `startTask()` → `enqueue()` in SQLite → the service takes `nextQueued()` → `resolveApkUrl()` → `downloadApk()` (to `.apk.part`, validates the ZIP signature `PK\x03\x04`) → Shizuku or Android intent.

## Scraping (mcpelife.com)

- Catalog: regex for `mcpelife.com/minecraft-pe-X-Y/` (release) and `mcpelife.com/minecraft-X-Y/` (beta). Note: betas like `26.70.26` are detected because they do not appear as releases.
- Download page: `<pageUrl>/download/<1-9>/`; the real APK comes from `dl.minecraftandroid.net` (that host is preferred).
- Structure verified on 2026-12-15: the home page returns releases `26.70` and betas `27.0.20`–`27.0.22`.
- If the site changes its HTML, only `McpeScraper` needs to be touched. The original probe (`scout.py`, `mcpelife_report.txt`) was deleted on 2026-12-15.

## Conventions

- Code without comments; existing exceptions are respected.
- UI in Spanish, direct tone. UI strings are **hardcoded in Kotlin** (only `app_name` lives in `strings.xml`); keep it that way unless explicitly refactored.
- No new dependencies if `HttpURLConnection`/SQLite already solve it.
- Versioning: bump `versionCode` **and** `versionName` in `app/build.gradle.kts` before publishing; the workflow uses `versionName` as the `vX.Y.Z` tag.

## Design ("refined Minecraft" system, 2026-12-15)

- Palette in `values/colors.xml`: charcoal with a green tint `mcpe_bg #0F1210` → `mcpe_surface #171B15` → `mcpe_surface_variant #1F241C`; grass green accent `mcpe_primary #8CBF4E`; amber secondary `mcpe_accent` (formerly `mcpe_cyan`, the old name no longer exists) and `mcpe_ok_surface` for success backgrounds.
- Typography: `sans-serif-condensed` bold for titles, **`monospace` for every data point** (versions, %, bytes, logs). Styles in `values/styles.xml` (`TextAppearance.MCPE.*`).
- Blocks, not floating cards: `Widget.MCPE.Card` = 6dp corners, 1dp bevel, `cardElevation 0`, no gradients. `Widget.MCPE.Card.Block` = 2dp bevel.
- Buttons: `Widget.MCPE.Button.Primary` (green), `.Outlined`, `.Ghost`.
- Custom 2dp-stroke vector icons in `res/drawable/ic_*`; never emojis or glyphs as icons.
- Discarded and forbidden to reintroduce: channel gradients, `sheet_variant_picker`, `menu/drawer_menu`, decorative uppercase labels, filler copy.

## Build / deploy

- CI `.github/workflows/build.yml` on push to `main`: sign, verify with `apksigner`, artifact and GitHub Release.
- Requires 4 secrets: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`.
- Local keystore: `~/.local/share/android-keys/kael-release.p12` (PKCS12, RSA 3072, alias `kael`). It is Kael's **universal key**, shared with the rest of his apps; backed up in Bitwarden. **Same key forever** or Android refuses to update.
- `scripts/build-release.sh` (local), `scripts/setup-signing.sh` (uploads the secrets from the universal key), `scripts/publish.sh` (commit+push).
- **Do not build here**: the Latitude E6420 cannot handle Gradle + SDK. It is built in CI (or wherever JDK 17 + SDK 35 are available).

## STATUS (2026-12-15)

- **v1.1.0 (redesign)**: UI rebuilt with the "refined Minecraft" system (see Design section) and `DownloadsActivity` now inflates `item_download_card.xml`. Bugs closed that day: `remove()` deletes any state except `downloading`; if Shizuku fails the installation the APK is kept and the system installer is offered (`INSTALLER_OPENED`); "Resume" works after restarting the app; search understands `1.26.70`, `beta 27.0.20` and `b:`; `startQueueService` does not start the service when the queue is empty (Android 14 crash due to missing `startForeground`).
- **Signing solved**: universal keystore `~/.local/share/android-keys/kael-release.p12` (alias `kael`) created and uploaded as the repo's 4 secrets.
- Scraper verified working against the real site.
- Known debt: UI strings still in Kotlin; `DownloadRepository.onUpgrade` without migrations; `refreshPartialState()` only looks at the most recent `paused` row.
