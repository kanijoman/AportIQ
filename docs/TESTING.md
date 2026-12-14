# Testing (para Claude)
Regla de trabajo (TDD, regresión por bug, prueba de rojo): [CLAUDE.md](../CLAUDE.md). Este doc: cómo se prueba, qué hay, qué falta y cómo corre el CI.

## Mapa del documento
- Cómo diseñamos los tests -> TDD, estados alcanzables, invariantes, cálculo independiente, fakes.
- Checklist de esquinas -> lista obligatoria de casos frontera financieros al planificar tests.
- Qué no se escribe -> tests sin valor que no se añaden.
- Ejecutar -> comandos por módulo, entorno, limitaciones locales en Windows.
- Antes del PR -> `scripts/pre_pr.py`, prueba de rojo y hook opcional.
- Mapa de tests -> qué cubre cada módulo y recuentos.
- CI -> workflows, qué corre en cada PR y en `main`.
- Pruebas en dispositivo -> guion por flujo, plantilla de hallazgo y registro de rondas.
- Cobertura y huecos -> estado actual y lo que falta (con issue).

## Cómo diseñamos los tests
- **TDD siempre** (CLAUDE.md): rojo → verde → refactor; un bug nace con su test de regresión que reproduce el fallo exacto.
- **Estados alcanzables**: el estado de partida se construye con los tipos de dominio y jugando eventos por el ledger (`LedgerProjector`), no con entidades Room a mano que el sistema nunca produciría. Los builders compartidos (`testFixtures`) están pendientes (#231); mientras, reutiliza los helpers del fichero de test vecino antes de crear otro.
- **Cálculo independiente**: los importes esperados se calculan a mano en el test (comentario con la cuenta) o con un ejemplo de referencia documentado; nunca repitiendo la fórmula de la implementación.
- **Invariantes** además de valores: conservación de efectivo y cantidades, replay idempotente, transferencias que suman cero, orden estable.
- **Fronteras con fakes**: red (`FakeTransport`, stubs de proveedor), broker (`FakeBroker` del contrato), BD Room en memoria con Robolectric. Sin librerías de mocks.
- **Tiempo determinista**: relojes inyectados (lambdas o `Clock`); nada de `Thread.sleep` ni hora real.
- **Errores**: `assertThrows` comprobando el motivo (mensaje o código de razón), no `@Test(expected = …)`, que acepta cualquier excepción del mismo tipo.

## Checklist de esquinas
Al planificar tests de una feature o un bug, recorre la lista y elige las que apliquen; cada bug nuevo añade su esquina si no estaba.
- **Fronteras de tiempo**: inicio/fin de periodo (inclusivo/exclusivo), fin de mes y de año, días sin sesión, cierres anticipados, cambio de horario (DST), zonas horarias del mercado frente a UTC.
- **Point-in-time**: `observedAt` frente a `receivedAt`; datos recibidos después del instante valorado; correcciones retroactivas; nada del futuro en decisiones ni backtests.
- **Divisas**: misma divisa, cruce, dirección del FX (base/quote), FX ausente u obsoleto, redondeo a la unidad mínima.
- **Decimales**: cero, negativos, escalas distintas del mismo valor (`compareTo` frente a `equals`), divisiones no exactas.
- **Ledger**: ventas parciales y totales, venta superior a la posición, comisiones en compra y venta, reversión y corrección, transferencias entre cuentas, eventos `LEGACY_UNATTRIBUTED`.
- **Idempotencia y replay**: aplicar dos veces, reiniciar a mitad (tras persistir y antes de sincronizar), reimportar.
- **Datos tardíos, duplicados o corregidos**: mismo timestamp con otra fuente o base, huecos en series, snapshots que faltan.
- **Aislamiento**: entre carteras, entre cuentas y entre paper y real.
- **Ciclo de vida Android**: cancelación de corrutinas (`CancellationException` propagada), worker reintentado, proceso muerto y reabierto, BD reabierta.
- **Fail closed**: cada dato requerido ausente, obsoleto o inconsistente produce rechazo, no un valor por defecto.

## Qué no se escribe
- Tests de constantes o defaults sueltos (si hace falta, una tabla parametrizada).
- Tests que solo comprueban que un valor pasa sin cambios por un constructor.
- Texto exacto de mensajes salvo los críticos (motivo de rechazo de riesgo, errores de usuario).
- Tests que replican la implementación o verifican interacciones internas.

## Ejecutar
Entorno (JDK 21 para Gradle, SDK 36, `local.properties`): [OPERATIONS.md](OPERATIONS.md). En PowerShell:
- `.\gradlew.bat :core:domain:test` — dominio, JUnit puro.
- `.\gradlew.bat :core:data:testDebugUnitTest` — Room y proveedores con Robolectric.
- `.\gradlew.bat :app:testDebugUnitTest` — app (ViewModel, workers, codecs) con Robolectric.
- Un test: añade `--tests "*NombreClase*"`. Ejecuta lo afectado; la suite completa la corre el CI.
- **Windows con rutas de usuario con espacios**: sin el `JAVA_TOOL_OPTIONS` de OPERATIONS, Robolectric no encuentra su runtime nativo. Aun con él, 4 tests de Room sobre fichero (`PortfolioDatabaseLedgerAtomicityTest`, `PortfolioDatabaseManualAccountTransactionTest`, `PortfolioDatabaseMigrationDeviceTest`) fallan con `SQLITE_CANTOPEN` solo en Windows (#278); el CI en Linux es la referencia.
- `connectedDebugAndroidTest` (2 tests en `core/data/src/androidTest`) necesita emulador o dispositivo; hoy no corre en ningún workflow (#48).

## Antes del PR
- `python scripts/pre_pr.py` (`--no-gradle` salta detekt y la prueba de rojo). Bloquea: rama `main`, rama sin rebase sobre `origin/main`, otro PR abierto, detekt en rojo, docs inconsistentes. Avisa: cambios sin commit y prueba de rojo sin rojo.
- `python scripts/red_proof.py`: ejecuta los tests unitarios nuevos o modificados de la rama (por módulo Gradle, filtrando por clase) contra la base en un `git worktree` (copia `local.properties`); deben fallar o no compilar. Compara commits. No cubre `androidTest`.
- `python scripts/size_report.py`: ficheros de `main` por encima de 300/500 líneas y cuánto los hace crecer la rama.
- `python scripts/release.py decide|app-notes|play-summary`: decisiones de la release (OPERATIONS «Release y firma»), con tests en `scripts/tests/test_release.py`.
- Los scripts tienen tests: `python -m unittest discover -s scripts/tests`.
- Hook opcional (lo activa el usuario; un agente no se concede permisos ni hooks): en `.claude/settings.local.json`, `PreToolUse` con matcher `Bash|PowerShell` y comando `python "$CLAUDE_PROJECT_DIR/scripts/pre_pr.py" --hook`, que bloquea `gh pr create` si falla algo bloqueante.

## Pruebas en dispositivo
Complementan los tests unitarios con la experiencia de uso en un móvil real (#303; la validación de paper trading e informe de riesgo es #232). Se usa el AAB/APK del último release de prueba (OPERATIONS «Release y firma»); la versión del build se anota en cada hallazgo. Una ronda = recorrer el guion con un build y dejar un informe `AAAA-MM-DD_ronda-dispositivo-N` en la carpeta de evaluaciones (dispositivo, build, flujos recorridos con OK/fallo, enlaces a los issues). Cada hallazgo es un issue (`bug` o `ux`) enlazado a #304.

Guion (datos de prueba, nunca reales; pestañas de la barra inferior):
1. **Cartera**: crear cartera, cuenta de broker y divisa base; cambiar de cartera y comprobar que el contexto se conserva al girar la pantalla.
2. **Operaciones**: depósito, compra y venta con instrumento y listing; un evento erróneo corregido con compensación (no editado).
3. **Paper**: crear propuesta, ver estimación de coste y exposición antes/después, aprobarla (texto de aprobación con precios y costes) y comprobar su caducidad.
4. **Rechazo por riesgo**: propuesta que supera un límite; el motivo se muestra en español y no hay orden.
5. **Kill switch** (pestaña Riesgo): activarlo, comprobar que toda propuesta nueva se rechaza, desactivarlo.
6. **Informe** (pestaña Informes): informe periódico (TWR, cobertura) e informe de riesgo.
7. **Copia de seguridad** (Informes): exportar con frase de 12+ caracteres, restaurar en el siguiente arranque; con frase errónea el fichero se rechaza y la base no cambia.
8. **Actualización** (#336): con la versión N instalada desde la pista interna de Play y la N+1 subida, el banner «Hay una versión nueva» aparece al abrir; «Actualizar» descarga sin cortar el uso; «Reiniciar» instala; «Ahora no» lo silencia hasta cerrar la app.
9. **Accesibilidad y adaptación**: TalkBack en cada pestaña (etiquetas, orden, filas de resumen leídas como una frase); fuente al 200 %; apaisado; tema claro/oscuro; splash en Android 12+ y en una versión anterior.

Plantilla de hallazgo (cuerpo del issue):
```
Pantalla / flujo:
Pasos:
Esperado:
Obtenido:
Captura:
Dispositivo (modelo, Android, fuente, TalkBack):
Build (versión / tag):
Tipo: bug | ux   Gravedad: bloquea | molesta | cosmético
Épica: #304
```

## Mapa de tests
| Módulo | Ficheros | Tests | Notas |
|---|---|---|---|
| `core/domain` | 45 | 416 | JUnit puro: ledger, rentabilidades, FX, riesgo, paper broker, backtesting, contratos |
| `core/data` | 49 | 273 | 36 con Robolectric: Room (transacciones, FK, migraciones; `RoomSchemaMigrationTest` recorre todos los esquemas exportados con `MigrationTestHelper`), repositorios, proveedores EODHD/BCE/Frankfurter, transporte HTTP |
| `app` | 23 | 104 | 11 con Robolectric: workers, codecs, runtime paper, gate preoperación, capturas de riesgo; textos de resumen (JUnit puro); `MainActivityUiFlowTest` en cuarentena con `@Ignore` (#230) |
| `core/data/src/androidTest` | 2 | 2 | reapertura de BD y migración v1 en dispositivo; no se ejecutan en CI |

Contratos compartidos: `BrokerPortContractTest` (fake de broker reutilizable por adaptadores reales).

## CI
- **`ci.yml` («CI»)**: en PRs a `main`, push a `main` y manual; `concurrency` cancela el run anterior de un PR.
  - Job requerido **«Android (tests + detekt + lint)»**: tests de scripts y `docs_consistency`; si el PR no es solo documentación, PoC de Python, `detekt`, tests unitarios debug de los tres módulos, lint de `app` y `core:data`, `assembleDebug` y esquemas Room como artefacto. En `main` y en runs manuales, además Kover con umbral.
  - Informativos (solo PRs): «Prueba de rojo» (`red_proof.py`) y «Tamaño de ficheros» (`size_report.py`).
- **`android-nightly.yml`**: manual; Java 21; el emulador falla en `macos-15` ARM (#48).
- **`android-release.yml`**: manual o al publicar release; AAB firmado si hay secretos (OPERATIONS).
- `main` está protegido por el ruleset «Protect main»: sin borrado ni force-push y con el check «Android (tests + detekt + lint)» requerido.

## Cobertura y huecos
Kover agrega la cobertura de líneas de los tests unitarios (debug en Android, JVM en dominio; excluye `@Composable`). Medida el 09/12/2026: **84,8 %** global (domain 89,0 %, data 87,6 %, app 35,6 %). El CI exige **≥ 82 %** en `main` (`koverVerifyUnit`); el umbral solo sube. Local: `.\gradlew.bat koverLogUnit` (o `koverHtmlReportUnit`). Huecos conocidos, cada uno con issue:
- `PortfolioViewModel` (1447 líneas) sin tests (#234); UI Compose en cuarentena (#230).
- Sin builders compartidos (#231); sin tests de propiedades (#253).
- Validación manual en dispositivo pendiente (#232); journeys E2E (#154) e integración entre capas (#153).
- Auditoría retrospectiva de cobertura (#80): `docs/evaluaciones/2026-12-06_test-coverage-audit-80.md`.
