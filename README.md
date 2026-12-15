# MCPE Installer

Aplicación Android personal para consultar versiones de Minecraft Bedrock, seleccionar una de sus nueve variantes, descargar el APK y gestionar la instalación.

## Qué incluye

- Catálogo Release/Beta obtenido desde MCPeLife, además de búsqueda manual (`release 26.70`, `beta 27.0.20`, `r:26.70` o `b:27.0.20`).
- Selección de las nueve variantes disponibles.
- Descargas en primer plano con notificación, reintentos, pausa y reanudación mediante archivos parciales.
- Cola de descargas e historial persistidos en SQLite.
- Registro local de eventos y errores, conservado entre ejecuciones.
- Instalación directa con Shizuku o apertura del instalador del sistema Android.
- Configuración y limpieza de caché.

La aplicación conserva el identificador `com.nixsys.mcpeinstaller` para mantener la identidad del paquete.

## Requisitos de compilación

- JDK 17.
- Gradle 8.9.
- Android SDK Platform 35 y Build Tools 35.0.0.

El workflow de GitHub Actions instala Gradle 8.9 y Android SDK automáticamente; no necesita un `gradlew` incluido en el repositorio.

## Firma de Release

La clave privada no se guarda en el repositorio. Esta app usa la **keystore universal personal** (misma llave para todas las APK de Kael):

- Archivo: `~/.local/share/android-keys/kael-release.p12` (PKCS#12, RSA 3072, alias `kael`).
- Respaldo: nota de Bitwarden `kael · android release key (universal)`.

Para conectar la firma con el repositorio:

```bash
bash scripts/setup-signing.sh
```

El script pide la contraseña de la keystore, la valida y carga estos Actions secrets:

- `ANDROID_KEYSTORE_BASE64`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

Sin GitHub CLI, crea los mismos cuatro secretos manualmente en `Settings → Secrets and variables → Actions` del repositorio.

Después de configurar los secretos, el push a `main` ejecuta el workflow `.github/workflows/build.yml`, compila `assembleRelease`, verifica la firma con `apksigner` y publica el APK como artefacto y como GitHub Release usando el `versionName` de `app/build.gradle.kts` (por ejemplo, `v1.0.0`).

Para compilar localmente, exporta las variables de firma y ejecuta:

```bash
export RELEASE_STORE_FILE="$HOME/.local/share/android-keys/kael-release.p12"
export RELEASE_STORE_PASSWORD='tu-contraseña'
export RELEASE_KEY_ALIAS='kael'
export RELEASE_KEY_PASSWORD='tu-contraseña'
bash scripts/build-release.sh
```

## Publicar cambios

Desde la raíz del repositorio:

```bash
bash scripts/publish.sh
```

El script prepara los cambios, crea un commit y hace push a `origin/main`. También puedes pasar una rama y un mensaje:

```bash
bash scripts/publish.sh main "Actualiza MCPE Installer"
```

La publicación Release solo funcionará cuando los cuatro secretos de firma estén configurados. No subas archivos `.jks`, `.keystore`, `*.p12`, contraseñas ni el archivo Base64 de la keystore.

## Actualizaciones futuras

Para cada actualización, incrementa `versionCode` y `versionName` en `app/build.gradle.kts`. El workflow toma automáticamente `versionName` para nombrar el APK y crear o actualizar la etiqueta correspondiente. No generes una keystore nueva para actualizar la aplicación.

## Nota sobre la primera instalación Release

La APK de desarrollo original y esta APK Release no comparten necesariamente la misma firma. Android puede impedir instalar Release encima de la versión debug. Si aparece un error de firma, desinstala la versión debug anterior antes de instalar la Release; esto elimina los datos locales de esa instalación.
