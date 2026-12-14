# Hoja de ruta, deuda y límites (para Claude)
Contexto estratégico; el backlog es GitHub Issues (épicas con sub-issues). Decisiones: [DECISIONS.md](DECISIONS.md). Auditoría de partida: [2026-12-09_auditoria-toma-de-control.md](evaluaciones/2026-12-09_auditoria-toma-de-control.md).

## Mapa del documento
- Fases -> orden de trabajo acordado el 09/12/2026 y épica de cada fase.
- Deuda técnica -> ficheros y funciones por encima de los umbrales (dividir al tocarlos).
- Límites conocidos -> lo que el producto no hace o hace con restricciones.
- Backlog -> dónde está y cómo consultarlo.
- Hecho -> resumen de lo construido antes de la toma de control.

## Fases
Orden acordado el 09/12/2026; una fase no empieza hasta cerrar la épica activa salvo acuerdo.
| Fase | Contenido | Épica |
|---|---|---|
| 0. Toma de control | Entorno, GitHub (ruleset, etiquetas), backlog en épicas, docs al modelo BasketLab, CI con gates de calidad | #233 |
| 1. Integridad | Bugs de la auditoría: gate de riesgo sin conectar, aislamiento paper/real, fingerprint de backtest, FX histórico, overrides, informes | #217 |
| 2. Modernización | AGP 9.5 + Gradle 9.9 + Kotlin integrado, Compose BOM, SDK 37, kotlinx.serialization, JUnit5 y propiedades en dominio | #255 |
| 3. Consolidación | DRY/SOLID (ViewModel, DAOs, motores), validación manual, UI tests | #245, #233 |
| 4. Producto útil | Copia de seguridad cifrada, ejecución manual asistida, importación de extractos de Trade Republic y conciliación, dividendos/splits/intereses; sin fiscalidad | #262 |
| 5. Estrategias | `:tools:backtest-cli`, bases de comparación, inferencia (bootstrap, PSR/DSR, SPA), candidatas, decisión por estrategia; integración señal → riesgo → paper | #270, #15 |
| Transversal | Ejecución paper y aprobación; riesgo y límites; datos y universo; investigación de brokers (Trade Republic primero) | #247, #248, #249, #272 |
| Transversal | UI/UX, identidad de marca y builds de prueba en dispositivo (AAB en pruebas internas de Play). Salvo #302 (releases, ya en curso), avanza tras la épica activa | #304 |
| 6. Go/no-go ejecución real | Con la evidencia de la investigación de brokers | #273 (`deferred`) |
| 7. Autonomía | Diferida sin fecha | #273 (`deferred`) |

## Deuda técnica (>500 líneas o funciones >40; dividir al tocarlos)
| Fichero | Líneas | Problema | Issue |
|---|---|---|---|
| `app/src/main/java/com/aportiq/app/PortfolioViewModel.kt` | 1447 | god class: construye BD y colaboradores, calcula, exporta | #234 |
| `core/data/src/main/kotlin/com/aportiq/core/data/PortfolioDatabase.kt` | 1001 | 16 entidades, DAOs con reglas de negocio, migraciones | #235 |
| `core/domain/src/main/kotlin/com/aportiq/core/domain/BacktestExecutionEngine.kt` | 785 | `run` ≈ 494 líneas; validación triplicada | #236 |
| `core/domain/src/main/kotlin/com/aportiq/core/domain/PaperBroker.kt` | 742 | `submitOrder` ≈ 99 líneas; claves por instrumento | #237 |
| `core/domain/src/main/kotlin/com/aportiq/core/domain/PortfolioPerformance.kt` | 593 | mezcla rendimiento, overrides y valoración de mercado | #241, #243 |
Duplicaciones (mappers de ledger ×4, reversiones ×3, transportes FX ×2, calendario EODHD ×2, métricas de drawdown ×2, regex de divisa ×48): épica #245.

## Límites conocidos
- **Ninguna estrategia validada**: solo el contrato de señal y una hipótesis sin validar (STRATEGY).
- **Ejecución real no viable con el diseño actual**: Trade Republic sin API oficial; IBKR exige gateway siempre encendido. Ejecución manual asistida (DECISIONS).
- **Copia de seguridad solo manual**: cifrada y exportable desde la pestaña Informes (#256), sin copia automática ni programada; no incluye precios ni FX y la restauración exige reiniciar la app (OPERATIONS «Copias de seguridad»).
- **WorkManager no garantiza la hora**: válido para un ciclo EOD tolerante a huecos, no para nada sensible al tiempo: el informe de riesgo acepta días sin snapshot.
- **Datos**: solo EOD; cotizaciones paper solo XNAS/XNYS en USD; cobertura europea sin validar (#78).
- **Sin fiscalidad** por decisión.
- **Tests locales en Windows**: 4 tests de Room sobre fichero fallan con `SQLITE_CANTOPEN` (#278).

## Backlog
Fuente única: GitHub Issues. `gh issue list --label epic` para las épicas; `gh api repos/kanijoman/AportIQ/issues/<N>/sub_issues` para sus hijos. Aquí no se duplica.

## Hecho (resumen)
Construido entre el 04/12 y el 09/12/2026 (#1–#200): arquitectura y dominio v0.1; Foundation Android con Room; ledger multicartera y por cuenta con transferencias y correcciones; instrumentos, listings y mapeos de proveedor; FX BCE + Frankfurter; precios EOD EODHD con calendario y overrides; TWR/MWR y benchmarks; perfiles de riesgo y guardas preoperación; snapshots e informe de riesgo; informes periódicos con CSV; paper broker persistente con aprobación y auditoría; backtesting point-in-time con costes, corporate actions, universo PIT, walk-forward y métricas. Historia detallada en `docs/evaluaciones/2026-12-09_historia-*.md`.
