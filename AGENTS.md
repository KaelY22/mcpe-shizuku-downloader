# MCPE Installer

App Android **personal** (Kael) para bajar e instalar Minecraft Bedrock desde mcpelife.com. Paquete fijo `com.nixsys.mcpeinstaller` (no cambiarlo: rompe actualizaciones).

## Stack

- Kotlin + **XML layouts + ViewBinding** (NO Compose, no migrar). Material 3, AppCompat.
- minSdk 26 · target/compile 35 · JDK 17 · Gradle 8.9 (sin `gradlew` en repo, lo pone el CI).
- Persistencia: `SQLiteOpenHelper` a mano (`DownloadRepository`) + `SharedPreferences` (`AppSettings`).
- Sin DI, sin Room, sin Retrofit: HTTP con `HttpURLConnection`, corrutinas + `StateFlow`.
- Shizuku 13.1.5 (`api` + `provider`) como método de instalación privilegiado.

## Arquitectura

| Archivo | Rol |
|---|---|
| `ui/MainActivity.kt` | Catálogo release/beta, búsqueda manual, diálogo de 9 variantes, panel de descarga |
| `ui/DownloadsActivity.kt` | Cola + historial (vistas construidas en código, no hay adapter) |
| `ui/SettingsActivity.kt` | Método de instalación, Shizuku, batería, caché |
| `ui/LogsActivity.kt` · `data/AppLog.kt` | Log de texto en `filesDir/logs`, rota a 1 MB |
| `ui/VariantPresentation.kt` | Nombres/descripciones humanas de las variantes + parseo de búsqueda |
| `ui/VariantAdapter.kt` | RecyclerView del diálogo de variantes |
| `ui/AndroidInstallActivity.kt` | Pide "orígenes desconocidos" y abre el instalador del sistema |
| `service/DownloadForegroundService.kt` | Cola, descarga, notificación, instalación. `StateFlow` estático = fuente de UI |
| `data/McpeScraper.kt` | Scraping mcpelife + descarga HTTP con `Range` (reanudar) |
| `data/DownloadRepository.kt` | SQLite: `queued/downloading/paused/completed/failed/cancelled/installer_opened` |
| `data/AppSettings.kt` | Prefs, dir de caché APK (`cacheDir/apks`), formateo de bytes |
| `data/ApkInstaller.kt` | Intent del instalador de Android vía FileProvider |
| `shizuku/ShizukuInstaller.kt` | `pm install -r -d -S <size>` por proceso remoto de Shizuku |

Flujo: Main → `startTask()` → `enqueue()` en SQLite → servicio toma `nextQueued()` → `resolveApkUrl()` → `downloadApk()` (a `.apk.part`, valida firma ZIP `PK\x03\x04`) → Shizuku o intent Android.

## Scraping (mcpelife.com)

- Catálogo: regex de `mcpelife.com/minecraft-pe-X-Y/` (release) y `mcpelife.com/minecraft-X-Y/` (beta). Ojo: los betas tipo `26.70.26` se detectan porque no aparecen como release.
- Página de descarga: `<pageUrl>/download/<1-9>/`; el APK real sale de `dl.minecraftandroid.net` (se prefiere ese host).
- Estructura verificada el 2026-12-15: home da releases `26.70` y betas `27.0.20`–`27.0.22`.
- Si el sitio cambia el HTML hay que tocar solo `McpeScraper`. `scout.py` + `mcpelife_report.txt` fueron el sondeo original (candidatos a borrar).

## Convenciones

- Código sin comentarios; excepciones ya existentes se respetan.
- UI en español, tono directo. Strings de UI **hardcodeados en Kotlin** (solo `app_name` está en `strings.xml`); seguir así salvo refactor explícito.
- Nada de dependencias nuevas si `HttpURLConnection`/SQLite ya resuelven.
- Versionado: subir `versionCode` **y** `versionName` en `app/build.gradle.kts` antes de publicar; el workflow usa `versionName` como tag `vX.Y.Z`.

## Build / deploy

- CI `.github/workflows/build.yml` en push a `main`: firma, verifica con `apksigner`, artefacto y GitHub Release.
- Requiere 4 secrets: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`.
- Keystore local: `~/.local/share/android-keys/kael-release.p12` (PKCS12, RSA 3072, alias `kael`). Es la **llave universal** de Kael, compartida con el resto de sus apps; respaldo en Bitwarden. **Misma clave para siempre** o Android rechaza actualizar.
- `scripts/build-release.sh` (local), `scripts/setup-signing.sh` (sube los secrets desde la llave universal), `scripts/publish.sh` (commit+push).
- **No compilar aquí**: la Latitude E6420 no aguanta Gradle + SDK. Se construye en CI (o donde haya JDK 17 + SDK 35).

## ESTADO (2026-12-15)

- **Firma resuelta**: keystore universal `~/.local/share/android-keys/kael-release.p12` (alias `kael`) creada y subida como 4 secrets del repo. El run del 12-14 había fallado en "Validate signing secrets".
- Código 1.0.0 completo (`versionCode 2` / `versionName 1.0.0`) → el siguiente push genera el Release `v1.0.0` firmado. Único release previo: `latest-apk` (debug, 12-08) → hay que desinstalar esa build antes de instalar la release (firma distinta).
- Scraper verificado funcionando contra el sitio real.
- Basura commiteada: `mcpe_installer.zip` (351 KB), `mcpelife_report.txt`, `scout.py`.
