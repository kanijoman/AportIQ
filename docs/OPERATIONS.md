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
- **JDK 17** para `jvmToolchain(17)` de `:core:domain`: si no está instalado, el plugin foojay de `settings.gradle.kts` lo descarga.
- **Android SDK** con cmdline-tools: `sdkmanager "platform-tools" "platforms;android-36" "build-tools;36.0.0"`.
- **`local.properties`** en la raíz con `sdk.dir=<ruta al SDK>` (en Windows, escapar `:` y `\`), o `ANDROID_HOME`. No se versiona (`.gitignore`).
- Python 3.10+ solo para el arnés `tools/data-provider-poc/`.
- Comandos desde la raíz:
  - `./gradlew :core:domain:test :core:data:testDebugUnitTest :app:testDebugUnitTest` -> tests unitarios (lo que ejecuta el CI).
  - `./gradlew detekt :app:lintDebug :core:data:lintDebug` -> calidad con baseline (`config/detekt/`, `*/lint-baseline.xml`).
  - `./gradlew koverLogUnit` -> cobertura agregada.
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
| CI | `.github/workflows/ci.yml` | PR a `main`, push a `main`, manual | job requerido «Android (tests + detekt + lint)», prueba de rojo y tamaño informativos; Kover en `main` (detalle en [TESTING](TESTING.md)) |
| Release | `.github/workflows/release.yml` | lunes 01:17 UTC (noche del domingo al lunes) y manual (`version`, `force`, `dry_run`) | decide con `scripts/release.py` si hay algo que publicar y la versión; genera las notas y lanza Android release |
| Android release | `.github/workflows/android-release.yml` | lo lanza Release (manual con `version` obligatoria) | tests, `bundleRelease` firmado, comprobación de la firma, tag `vX.Y.Z` y GitHub Release con el AAB; deja en el resumen el enlace, el `versionCode` y las notas para Play |
| Android Nightly | `.github/workflows/android-nightly.yml` | solo manual | tests, `connectedDebugAndroidTest` en emulador (macOS, API 35), AAB; entorno de emulador pendiente (#48) |

- La persistencia instrumentada no se considera validada hasta que `connectedDebugAndroidTest` pase en CI.
- Ningún workflow publica en Play Console. Solo Release y Android release escriben (`contents: write`, para tag y release).
- Si cambia el nombre del job requerido, actualizar el ruleset «Protect main» en el mismo PR.
- Baselines (detekt, lint): solo se regeneran al reducir deuda, nunca para admitir un hallazgo nuevo.
- Lint no ejecuta los avisos de versiones (`GradleDependency`, `NewerVersionAvailable`, `AndroidGradlePluginVersion`, `OldTargetApi`): dependen de lo publicado ese día y de los SDK de la máquina, y romperían el CI sin cambios; las versiones las gestionan Dependabot y la épica #255.

## Release y firma

- Entregable: AAB (`app/build/outputs/bundle/release/*.aab`), subido a mano a la pista de pruebas internas de Play Console. No se distribuye APK.
- **Cadencia**: una release semanal, el lunes a primera hora (cron `17 1 * * 1`, 02:17-03:17 en Madrid; no a la hora en punto, donde GitHub descarta más disparos; un disparo descartado no deja rastro: si el lunes no hay run `schedule`, lanzar Release a mano), y las intermedias que se quieran lanzando Release a mano. Sin cambios en la app (`app/`, `core/`, `gradle/`, ficheros de build; no docs ni tests) desde el último tag, el lunes no se publica nada; `force` publica igualmente. La versión es la siguiente menor (`0.N+1.0`) o la forzada con `version` (X.Y.Z posterior a la última). `dry_run` muestra versión y notas sin publicar.
- **Flujo**: Release decide y lanza Android release, que construye desde `main`, crea el tag y la GitHub Release con `aportiq-X.Y.Z.aab` y escribe en el resumen del run lo que hace falta para subirlo a mano a Play (enlace, `versionCode`, notas de hasta 500 caracteres). La release guarda el `versionCode` en su cuerpo (`versionCode N`) para comparar con el siguiente: Play rechaza uno que no sea mayor. Si falta cualquier secreto de firma, el workflow falla (no hay AAB sin firmar publicable).
- **Actualización dentro de la app (#336)**: la app consulta a Play (In-App Updates, `PlayUpdateGateway`) al abrirse y al volver a primer plano; si hay un `versionCode` mayor ofrece una actualización **flexible** (nunca inmediata: ningún `updatePriority` fuerza nada). Solo funciona en builds instalados desde Play (pista interna incluida); el debug y el AAB sin pasar por Play no ven actualizaciones y la app lo ignora. Sube el `versionCode` de cada release (ya lo hace `run_number`) para que Play la considere mayor.
- **Notas de la release (#338)**: las escribe cada PR, no se derivan de los títulos. `CHANGELOG.md` lleva una línea por cambio que el usuario nota (`- [Novedad|Mejora|Corrección] texto`, español llano, sin números de issue); `scripts/release.py changelog --since vX.Y.Z` toma las líneas nuevas desde el tag anterior (las de «Sin publicar» o de secciones de versión posteriores, menos las que ya estaban en ese tag) y las agrupa en Novedades / Mejoras / Correcciones; el cuerpo de la GitHub Release las lleva primero **con un máximo de 500 caracteres** (el límite de Play Console: si no caben, conserva bullets enteros por orden Novedades → Mejoras → Correcciones y cuenta el resto en «… y N cambios más»), pliega debajo «Todos los cambios» y la lista técnica de PRs (`<details>`), y las notas de Play salen de las mismas líneas. Cada entrada de CHANGELOG tiene como máximo 90 caracteres (un test lo comprueba sobre el fichero real y `pre_pr.py` avisa), de modo que unas cinco o seis caben enteras. Sin ninguna línea (una release de solo dependencias) caen a los títulos de PR para no publicar una release vacía. `pre_pr.py` avisa si un PR toca la app sin línea. Tras publicar, el título «Sin publicar» de CHANGELOG pasa a ser la versión.
- **Política de privacidad (Play la exige)**: `docs/privacidad/index.md`, publicada con GitHub Pages (origen `main` carpeta `/docs`; `docs/_config.yml` deja fuera el resto de docs) en `https://kanijoman.github.io/AportIQ/privacidad/`. Si la app cambia lo que trata (permisos, proveedores, datos enviados), se actualiza esa página en el mismo PR.
- **Gráficos de la ficha de Play**: icono 512 y gráfico de funciones en `design/brand/play/` (origen y regeneración en [UI.md](UI.md)); las capturas de teléfono salen de las pantallas rediseñadas (#300).
- **Primera subida**: se firma con la clave de subida y Play App Signing guarda la de distribución; el `applicationId` `com.fromthenorthlabs.aportiq` (el `namespace` de código sigue siendo `com.aportiq.app`) queda fijado al crear la app en Play. Un AAB de prueba local se genera con las cuatro variables de firma y `VERSION_CODE` explícito; la clave de subida y sus contraseñas se guardan fuera del repo y con copia de seguridad.
- Firma por variables de entorno leídas en `app/build.gradle.kts`: `ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`. Todas o ninguna: una configuración parcial hace fallar el build; sin ninguna se genera un AAB sin firmar, útil solo para validar.
- En GitHub Actions, el secreto `ANDROID_KEYSTORE_BASE64` se decodifica en `$RUNNER_TEMP` y define `ANDROID_KEYSTORE_PATH`; los otros tres vienen de secretos homónimos. El keystore nunca entra en el repositorio.
- `VERSION_CODE` = número de ejecución (`run_number`) de Android release, que solo crece (Play lo acepta mientras sea mayor que el último subido; no renombrar ni recrear el workflow, porque el contador se reiniciaría); en nightly, la hora UTC `yyDDDHHmm`, que nunca va a Play; 1 en local; `VERSION_NAME` = la versión X.Y.Z de la release (nightly: `0.1.<run>-nightly`; `0.1.0` en local).

## Secretos y datos privados

- Token EODHD: se introduce en la app y se guarda cifrado con AES-GCM; la clave vive en Android Keystore (`aportiq_eodhd_api_token_v1`) y en `SharedPreferences` privadas solo quedan IV y ciphertext (`app/src/main/java/com/aportiq/app/EodhdCredentialStore.kt`). Si no se puede descifrar, se borra y hay que volver a introducirlo.
- El token viaja en la query string de EODHD; las excepciones nunca lo incluyen (se redacta `api_token=***` y no se propaga la causa original; ver DATA_SOURCES).
- No hay credenciales de broker: la app no conecta con ningún broker real.
- Nunca en Git, issues, fixtures ni logs: tokens, extractos, posiciones, saldos ni datos identificables. Datos de prueba sintéticos.
- El arnés de la PoC lee `EODHD_API_TOKEN` y `TWELVE_DATA_API_KEY` del entorno; sus salidas se escriben fuera del repositorio.

## Copias de seguridad

- **Copia cifrada manual** (#256, pestaña Informes → «Copia de seguridad cifrada»). Contiene toda `aportiq.db` (libro contable, paper, perfiles de riesgo, decisiones y auditoría): volcado consistente con `VACUUM INTO` (incluye lo que aún está en el WAL), cifrado con AES-256-GCM y una clave derivada de tu contraseña (PBKDF2-HMAC-SHA256, 600 000 iteraciones, sal y nonce nuevos cada vez; la cabecera va autenticada). **No incluye** precios ni tipos de cambio: se vuelven a descargar. Extensión `.aiqbak`.
- **La contraseña no se guarda ni se puede recuperar**: sin ella la copia no se abre. Mínimo 12 caracteres; solo vive en memoria de la pantalla (nunca en estado guardado) y se borra tras usarla.
- **Procedimiento**: *exportar* → elegir dónde guardar el archivo (almacenamiento del sistema, nube o ordenador) → anotar la contraseña aparte. *Restaurar* → escribir la contraseña → «Restaurar desde una copia…» → elegir el archivo. La app descifra y **verifica** (autenticación, SHA-256 del manifiesto, integridad de SQLite, tablas esperadas, versión de esquema no superior a la de la app) y deja la copia preparada; al **reiniciar la app** (cerrarla del todo) sustituye la base antes de que Room la abra. Si la copia es de un esquema anterior, las migraciones normales la actualizan al abrir.
- **Red de seguridad**: la base sustituida queda como `aportiq.db.before-restore` en el almacenamiento privado de la app (una sola; la siguiente restauración la pisa). Lo registrado entre verificar y reiniciar se pierde. Solo se recupera con `adb`/exploración del dispositivo: no hay pantalla para ello.
- Una copia nueva sobre el mismo archivo la sobrescribe; conviene exportar tras sesiones largas de registro y antes de actualizar o desinstalar. No hay copia automática (`android:allowBackup="false"` sigue excluyendo la app de Auto Backup, a propósito: los datos no deben salir sin cifrar).
- El CSV de informes periódicos no es una copia: no permite reconstruir el ledger.

## Observabilidad

- El resultado de la sincronización EODHD (último intento, último éxito, nº de cierres, resultado y tipo de error) se guarda saneado en `SharedPreferences` y se muestra en la pantalla; nunca guarda respuestas del proveedor ni mensajes de excepción.
- Los workers devuelven en su `Data` de salida contadores y tipo de error; no hay logging de aplicación (`Log`) ni telemetría.
- Cada snapshot y valoración conserva la fuente y los timestamps de los precios y FX usados.

## Dependabot

- Configuración: `.github/dependabot.yml`. Ecosistemas `gradle` (catálogo `gradle/libs.versions.toml`, plugins y wrapper Gradle) y `github-actions`; los lunes a las 08:00 `Europe/Madrid`; máximo 2 PRs de Gradle y 1 de Actions; `rebase-strategy: disabled` (pedir `@dependabot rebase` al ir a integrar); prefijos `chore(deps)` y `chore(ci)`.
- Política: agrupar minor/patch en un PR por ecosistema e ignorar las versiones mayores. Las mayores (AGP, Gradle, Kotlin, Compose, compileSdk, Room…) se hacen a propósito como migración coordinada en un PR propio (#250, #251, #255).
- Revisión: Dependabot propone, no aprueba. CI en verde no basta: leer notas de versión y valorar el riesgo sobre persistencia, contabilidad y Robolectric. Versiones siempre explícitas, sin rangos dinámicos.

## CodeRabbit: revisión de PRs bajo demanda

- El repositorio tiene menos de 10 estrellas, así que CodeRabbit nunca revisa automáticamente. La configuración vive en `.coderabbit.yaml` con `auto_review` desactivado (#223).
- Pedir revisión con **un** comentario `@coderabbitai review` por PR de código de complejidad media o alta, cuando el PR esté completo. No pedirla para PRs de documentación, tests, configuración o arreglos pequeños.
- Una sola ronda: aplicar en el mismo PR los comentarios pertinentes (con test si tocan código), responder a los descartados con una línea de motivo y preguntar al usuario si hay duda.
- Los pushes posteriores no disparan otra revisión; no volver a pedirla en el mismo PR.
- Hallazgos válidos fuera del alcance del PR se convierten en issues.
- CodeRabbit omite los PRs de más de 100 ficheros; partir el cambio si se quiere revisión.
- Si CodeRabbit responde que no tiene cuota (rate limit), se ignora para ese PR: no se reintenta ni se espera; el PR sigue su curso con el CI y la revisión del usuario (decisión del usuario, 09/12/2026).

## Incidentes

- Ante datos incorrectos, discrepancias contables, credenciales comprometidas o comportamiento anómalo: no registrar nuevas operaciones ni órdenes paper, conservar la base y las trazas, revocar el token afectado en el proveedor y borrarlo de la app, conciliar contra el broker y reanudar solo tras revisión explícita.
- Corregir el ledger solo con eventos de corrección, nunca editando filas; toda corrección contable lleva prueba de regresión.

## Límites conocidos

- `.gitignore` ignora `*.csv` salvo fixtures sintéticos en `src/test/resources` y el universo público de la PoC: los extractos reales nunca se versionan.
- detekt 2.0 es alpha (única línea compatible con Kotlin 2.5) y se aplica desde la raíz, no por módulo (DECISIONS).
- Historia (supuestos de despliegue en servidor previos): [historia de OPERATIONS](evaluaciones/2026-12-09_historia-operations.md).
