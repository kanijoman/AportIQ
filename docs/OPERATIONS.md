# Operaciones (para Claude)

Cómo se prepara el entorno, se compila, se publica y se protege AportIQ (app Android local-first); arquitectura en [ARCHITECTURE](ARCHITECTURE.md), pruebas en [TESTING](TESTING.md), proveedores y credenciales de datos en [DATA_SOURCES](DATA_SOURCES.md).

## Mapa del documento

- Entorno local -> JDK 17 + 21, Android SDK, `local.properties` y comandos
- Windows: rutas con espacios -> fallo de Robolectric/SQLite y workaround
- CI y workflows -> qué ejecuta cada workflow y cuándo
- Release y firma -> AAB, secretos de firma y versionado
- Secretos y datos privados -> token EODHD, qué nunca se guarda en Git
- Copias de seguridad -> estado actual (no hay) y plan
- Observabilidad -> estado de sincronización y qué no se registra
- Dependabot -> alcance, política y revisión
- CodeRabbit: revisión de PRs bajo demanda -> cuándo pedirla y cómo procesarla
- Incidentes -> qué hacer ante datos erróneos o credenciales comprometidas
- Límites conocidos -> huecos operativos con issue

## Entorno local

- **JDK 21** como JDK de Gradle (`JAVA_HOME`): Robolectric con SDK 36 exige Java 21; CI usa Temurin 21.
- **JDK 17** instalado y detectable por Gradle: `:core:domain` usa `jvmToolchain(17)` y no hay plugin foojay para autoaprovisionarlo. Si Gradle no lo encuentra, declarar `org.gradle.java.installations.paths` en `~/.gradle/gradle.properties`.
- **Android SDK** con cmdline-tools: `sdkmanager "platform-tools" "platforms;android-36" "build-tools;36.0.0"`.
- **`local.properties`** en la raíz con `sdk.dir=<ruta al SDK>` (en Windows, escapar `:` y `\`), o `ANDROID_HOME`. No se versiona; hoy `.gitignore` no lo excluye, ver límites.
- Python 3.10+ solo para el arnés `tools/data-provider-poc/`.
- Comandos desde la raíz:
  - `./gradlew test` -> tests unitarios de dominio, Room bajo Robolectric y app.
  - `./gradlew :app:assembleDebug` -> APK debug de validación.
  - `./gradlew :app:bundleRelease` -> AAB de distribución.
  - `./gradlew :core:data:connectedDebugAndroidTest` -> tests instrumentados de Room (dispositivo o emulador).
  - `python3 -m unittest discover -s tools/data-provider-poc/tests -v` -> comprobaciones locales de la PoC.

## Windows: rutas con espacios

- Si la ruta del perfil de usuario contiene un espacio, Robolectric no encuentra su jar de runtime nativo (la ruta llega con `%20`) y SQLite no puede abrir la base: fallan los tests Room/Robolectric.
- Workaround: `JAVA_TOOL_OPTIONS=-Dmaven.repo.local=C:\m2repo -Djava.io.tmpdir=C:\tmp\jvm` (directorios sin espacios, creados previamente).
- Aun así, 4 tests Room basados en fichero fallan con `SQLITE_CANTOPEN` en Windows. CI en Linux es la referencia: un rojo solo local en esos tests no bloquea, uno en CI sí.

## CI y workflows

| Workflow | Fichero | Disparo | Hace |
|---|---|---|---|
| Android CI | `.github/workflows/android-foundation.yml` | push a `main`, `feature/**`, `fix/**`, `ci/**`; PR a `main` | JDK 21, SDK 36; PoC Python; `./gradlew test :app:assembleDebug`; sube informes de test (7 días) y esquemas Room (30 días) |
| Android Release Validation | `.github/workflows/android-release.yml` | manual o GitHub Release publicado | tests, debug y `bundleRelease`; sube el AAB (30 días) y esquemas |
| Android Nightly | `.github/workflows/android-nightly.yml` | solo manual | tests, `connectedDebugAndroidTest` en emulador (macOS, API 35), AAB; entorno de emulador pendiente (#48) |

- La persistencia instrumentada no se considera validada hasta que `connectedDebugAndroidTest` pase en CI.
- Ningún workflow publica en Play Console ni tiene permisos de escritura (`contents: read`).
- Rediseño previsto de CI (concurrency, job requerido, lint/detekt, Kover): #228, #224, #225, #226.

## Release y firma

- Entregable: AAB (`app/build/outputs/bundle/release/*.aab`), subido a mano a Play Console. No se distribuye APK.
- Firma por variables de entorno leídas en `app/build.gradle.kts`: `ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`. Todas o ninguna: una configuración parcial hace fallar el build; sin ninguna se genera un AAB sin firmar, útil solo para validar.
- En GitHub Actions, el secreto `ANDROID_KEYSTORE_BASE64` se decodifica en `$RUNNER_TEMP` y define `ANDROID_KEYSTORE_PATH`; los otros tres vienen de secretos homónimos. El keystore nunca entra en el repositorio.
- `VERSION_CODE` = número de ejecución del workflow (por defecto 1); `VERSION_NAME` = `0.1.<run>` (por defecto `0.1.0`). Nightly y release pueden colisionar en `versionCode` (#228).

## Secretos y datos privados

- Token EODHD: se introduce en la app y se guarda cifrado con AES-GCM; la clave vive en Android Keystore (`aportiq_eodhd_api_token_v1`) y en `SharedPreferences` privadas solo quedan IV y ciphertext (`app/src/main/java/com/aportiq/app/EodhdCredentialStore.kt`). Si no se puede descifrar, se borra y hay que volver a introducirlo.
- El token viaja en la query string de EODHD y puede acabar en mensajes de excepción (bug #216).
- No hay credenciales de broker: la app no conecta con ningún broker real.
- Nunca en Git, issues, fixtures ni logs: tokens, extractos, posiciones, saldos ni datos identificables. Datos de prueba sintéticos.
- El arnés de la PoC lee `EODHD_API_TOKEN` y `TWELVE_DATA_API_KEY` del entorno; sus salidas se escriben fuera del repositorio.

## Copias de seguridad

- Hoy **no hay copia de seguridad**: `android:allowBackup="false"` en `app/src/main/AndroidManifest.xml` excluye la app de Auto Backup, y no existe exportación del ledger. Desinstalar, borrar datos o perder el dispositivo pierde las carteras.
- El CSV de informes periódicos no es una copia: no permite reconstruir el ledger.
- Plan: copia cifrada exportable e importable del ledger que reconstruya estado y auditoría sin duplicar eventos (#256).

## Observabilidad

- El resultado de la sincronización EODHD (último intento, último éxito, nº de cierres, resultado y tipo de error) se guarda saneado en `SharedPreferences` y se muestra en la pantalla; nunca guarda respuestas del proveedor ni mensajes de excepción.
- Los workers devuelven en su `Data` de salida contadores y tipo de error; no hay logging de aplicación (`Log`) ni telemetría.
- Cada snapshot y valoración conserva la fuente y los timestamps de los precios y FX usados.

## Dependabot

- Configuración: `.github/dependabot.yml`. Ecosistemas `gradle` (catálogo `gradle/libs.versions.toml`, plugins y wrapper Gradle) y `github-actions`; los lunes a las 08:00 `Europe/Madrid`; máximo 5 PRs abiertos por ecosistema; prefijos `chore(deps)` y `chore(ci)`.
- Política: agrupar minor/patch en un PR por ecosistema e ignorar las versiones mayores. Las mayores (AGP, Gradle, Kotlin, Compose, compileSdk, Room…) se hacen a propósito como migración coordinada en un PR propio (#250, #251, #255).
- Estado del fichero: hoy solo agrupa minor/patch de Actions; agrupar Gradle e ignorar mayores está pendiente de aplicar (#228).
- Revisión: Dependabot propone, no aprueba. CI en verde no basta: leer notas de versión y valorar el riesgo sobre persistencia, contabilidad y Robolectric. Versiones siempre explícitas, sin rangos dinámicos.

## CodeRabbit: revisión de PRs bajo demanda

- El repositorio tiene menos de 10 estrellas, así que CodeRabbit nunca revisa automáticamente. La configuración vive en `.coderabbit.yaml` con `auto_review` desactivado (#223).
- Pedir revisión con **un** comentario `@coderabbitai review` por PR de código de complejidad media o alta, cuando el PR esté completo. No pedirla para PRs de documentación, tests, configuración o arreglos pequeños.
- Una sola ronda: aplicar en el mismo PR los comentarios pertinentes (con test si tocan código), responder a los descartados con una línea de motivo y preguntar al usuario si hay duda.
- Los pushes posteriores no disparan otra revisión; no volver a pedirla en el mismo PR.
- Hallazgos válidos fuera del alcance del PR se convierten en issues.
- CodeRabbit omite los PRs de más de 100 ficheros; partir el cambio si se quiere revisión.

## Incidentes

- Ante datos incorrectos, discrepancias contables, credenciales comprometidas o comportamiento anómalo: no registrar nuevas operaciones ni órdenes paper, conservar la base y las trazas, revocar el token afectado en el proveedor y borrarlo de la app, conciliar contra el broker y reanudar solo tras revisión explícita.
- Corregir el ledger solo con eventos de corrección, nunca editando filas; toda corrección contable lleva prueba de regresión.

## Límites conocidos

- `.gitignore` no excluye `local.properties`, `build/`, `.gradle/` ni `.kotlin/` (hoy solo por exclusión local de Git) e ignora `*.csv` globalmente (#228).
- Release Validation y Nightly siguen con JDK 17 y ejecutan `test`, que requiere JDK 21; no se han ejecutado desde que CI pasó a JDK 21 y previsiblemente fallarán hasta alinearlos (#228).
- Historia (supuestos de despliegue en servidor previos): [historia de OPERATIONS](evaluaciones/2026-12-09_historia-operations.md).
