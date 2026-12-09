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
- `python scripts/pre_pr.py` (llega con #227). Bloquea: rama `main`, rama sin rebase sobre `origin/main`, detekt en rojo, docs inconsistentes. Avisa: cambios sin commit y prueba de rojo sin rojo.
- `python scripts/red_proof.py`: ejecuta los tests nuevos o modificados de la rama contra la base en un `git worktree`; deben fallar (rojo). Compara commits.
- Hook opcional (lo activa el usuario; un agente no se concede permisos ni hooks): en `.claude/settings.local.json`, `PreToolUse` con matcher `Bash|PowerShell` y comando `python "$CLAUDE_PROJECT_DIR/scripts/pre_pr.py" --hook`, que bloquea `gh pr create` si falla algo bloqueante.

## Mapa de tests
| Módulo | Ficheros | Tests | Notas |
|---|---|---|---|
| `core/domain` | 34 | 352 | JUnit puro: ledger, rentabilidades, FX, riesgo, paper broker, backtesting, contratos |
| `core/data` | 38 | 227 | 28 con Robolectric: Room (transacciones, FK, migraciones), repositorios, proveedores EODHD/BCE/Frankfurter, transporte HTTP |
| `app` | 16 | 62 | 10 con Robolectric: workers, codecs, runtime paper, capturas de riesgo; `MainActivityUiFlowTest` en cuarentena con `@Ignore` (#230) |
| `core/data/src/androidTest` | 2 | 2 | reapertura de BD y migración v1 en dispositivo; no se ejecutan en CI |

Contratos compartidos: `BrokerPortContractTest` (fake de broker reutilizable por adaptadores reales).

## CI
- **`android-foundation.yml` («Android CI»)**: en push a `main` y en PRs. Ubuntu, Java 21, SDK 36. Compila y prueba la PoC de Python, ejecuta `./gradlew test :app:assembleDebug` y sube informes de tests y los esquemas Room. Hoy sin `concurrency` (cada push a un PR corre dos veces) y ejecuta tests debug y release; lo sustituye `ci.yml` con job requerido, detekt, lint, Kover y prueba de rojo informativa (#228).
- **`android-nightly.yml`**: manual; el emulador falla en `macos-15` ARM (#48).
- **`android-release.yml`**: manual o al publicar release; AAB firmado si hay secretos (OPERATIONS).
- `main` está protegido por el ruleset «Protect main» (sin borrado ni force-push); el check requerido se añade con #228.

## Cobertura y huecos
Sin medición automática todavía (Kover llega con #225). Huecos conocidos, cada uno con issue:
- `PortfolioViewModel` (1360 líneas) sin tests (#234); UI Compose en cuarentena (#230).
- Esquemas Room v4–v8 y de las BD de FX y precios sin exportar; `MigrationTestHelper` no usable (#229).
- Sin builders compartidos (#231); sin tests de propiedades (#253).
- Validación manual en dispositivo pendiente (#232); journeys E2E (#154) e integración entre capas (#153).
- Auditoría retrospectiva de cobertura (#80): `docs/evaluaciones/2026-12-06_test-coverage-audit-80.md`.
