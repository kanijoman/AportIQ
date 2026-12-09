# Auditoría de toma de control (09/12/2026)

Origen: revisión completa del proyecto al asumir su desarrollo (código, documentación, CI, PRs, backlog, entorno local), con tres auditorías en paralelo (modelo de trabajo de BasketLab, docs/CI/entorno, código y tests) y verificación manual de los hallazgos críticos. Las cifras son del 09/12/2026 sobre `main` = `2627a1d`.

Decisiones derivadas (09/12/2026), registradas en [DECISIONS.md](../DECISIONS.md):
- Adoptar el modelo de trabajo de BasketLab.
- Entorno local por línea de comandos (JDK 17 + 21, SDK 36).
- Calidad con detekt, Kover y lint con baseline.
- Primero la épica de integridad; después la modernización del stack.
- Ejecución manual asistida; investigación de brokers empezando por Trade Republic.
- Sin fiscalidad.
- Objetivo de las estrategias: batir al mercado, con criterio estadístico previo; investigación en Kotlin.

Los hallazgos se convirtieron en issues dentro de épicas (`gh issue list --label epic`). Las referencias `archivo:línea` son las del commit citado.

## Diagnóstico

**Stack real**
- Kotlin 2.5.0, AGP 8.13.2, Gradle 8.14.3, KSP 2.3.15 (KSP2, compatible), Compose BOM 2025.10.01 (unos 14 meses de antigüedad).
- Room 2.8.5 (BD v9, más dos BD aparte: precios v3 y FX v1), WorkManager 2.12, JUnit4 + Robolectric 4.18.1.
- compile/target SDK 36, min SDK 26, JDK 17.
- Módulos `:app`, `:core:domain` (JVM puro, dependencias limpias), `:core:data`.
- Inyección de dependencias manual, sin Hilt.

**Documentación**
- Desfasada respecto al código. CLAUDE.md dice «definición/diseño», README «Foundation en curso», ARCHITECTURE y DECISIONS «stack sin decidir», FOUNDATION «BD v2».
- Faltan decisiones registradas: Android/Kotlin/Room, EODHD como proveedor, Frankfurter como respaldo de FX.
- BACKTESTING, EXECUTION, RISK y REPORTING están escritos como changelog por PR, no como estado vigente.
- Hay duplicados, contradicciones (confianza calibrada sí/no, multiusuario en TESTING y REPORTING, JDK 17 frente a 21), docs en inglés y docs fuera del mapa: FOUNDATION, DEPENDABOT, PROVIDER_INTEGRATION_CONTRACTS, STRATEGY_SIGNAL_CONTRACT y `docs/decisions/`.
- Ningún doc tiene «Mapa del documento».
- La numeración IP-xx no coincide con los números de issue desde IP-52.
- Las evaluaciones usan un formato de nombre distinto del que prescribe su README.

**CI y GitHub**
- `main` sin protección: no hay rulesets, ha habido pushes directos y `delete_branch_on_merge=false`.
- Hay 148 ramas remotas; unas 140 ya están integradas o cerradas.
- Mezcla de squash, merge y rebase.
- `android-foundation.yml` no tiene `concurrency`: cada push a un PR ejecuta el CI dos veces. Además corre tests de debug y de release.
- Falta en el CI: lint, detekt, cobertura y tests instrumentados.
- El nightly está pausado (#48: el emulador ARM falla en `macos-15`).
- Los `VERSION_CODE` de nightly y release pueden colisionar.
- Las plantillas de issue están rotas: formularios YAML guardados como `.md`.
- A `.gitignore` le faltan `local.properties`, `build/`, `.gradle/`, `.idea/` y `*.jks`.
- `*.csv` ignorado de forma global.
- Solo están exportados los esquemas Room v1–v3: faltan v4–v9 y los de las BD de FX y precios.
- No hay `foojay` para provisionar el toolchain.

**CodeRabbit**
- No hay `.coderabbit.yaml`.
- Omite todas las revisiones automáticas: «fewer than 10 stars».
- En 200 PRs solo hubo una revisión real (#148).

**Entorno local:** sin JDK, sin Android SDK y sin `local.properties`; `gradlew` no arranca. Python 3.11 funciona (`python`; `python3` es el stub de la Store).

**PRs abiertos**

| PR | Estado | Detalle |
|---|---|---|
| #200 | CI rojo | `PortfolioDatabaseMigrationDeviceTest` falla tras subir a v10 |
| #186 | Borrador | 97 commits por detrás, con conflictos; alcance ya integrado en #188 |
| #104 | Dependabot | Gradle 9, versión mayor, CI rojo |
| #107 | Dependabot | Compose BOM, CI rojo |

**Código: bugs confirmados**
- **R1.** `PreTradeRiskEvaluator`, `RiskProfileResolver` y `StrategySignalValidator` no se usan fuera de los tests. `approvePaperProposal` aprueba y envía sin ningún gate de riesgo (`PortfolioViewModel.kt:298-333`).
- **P1.** Los fills paper se escriben en el mismo `ledger_events` y en las mismas cuentas que lo real. Las cuentas no tienen modo PAPER o REAL.
- **B1.** `BacktestExperimentRunner.kt:27-28` sella el dataset y luego lo verifica contra sí mismo, así que la verificación nunca falla.
- **L3.** Los overrides de sesión se buscan por código EODHD (`US`) en precios EOD y por MIC en paper (`EodhdMarketPriceProvider.kt:104` frente a `EodhdPaperSessionCalendar.kt:64`).
- **A2.** `"\\n"` literal en los resúmenes de la UI (`PortfolioViewModel.kt:996-1007`).
- **A3.** `runCatching` y `catch(Exception)` se tragan `CancellationException` (`PortfolioViewModel.kt:1185,1347`).
- **B9.** La duración del drawdown es 1 en una curva solo creciente (`BacktestRiskMetrics.kt:115`).
- **R4.** Un perfil de riesgo inválido se informa como `INVALID_SIGNAL`.

**Código: riesgos**
- **F1/F2.** El FX de transacción exige `receivedAt <= eventTime` y no hay backfill, así que las operaciones en divisa anteriores a la sincronización bloquean las valoraciones para siempre. Además, `observedAt` de BCE y Frankfurter se fija a medianoche UTC.
- **F3.** Hay dos convenciones de FX opuestas (domain y backtesting).
- **M1.** No hay política de redondeo a unidades mínimas por divisa.
- **M2.** La escala del TWR crece sin `MathContext`.
- **M3.** Casos límite del MWR (series muy largas o muy cortas).
- **M5.** No existen eventos DIVIDEND, SPLIT ni INTEREST.
- **R2.** Las aprobaciones no caducan.
- **R5.** La antigüedad de la clasificación se mide con la edad máxima del dato de mercado.
- **R6/R7.** A la orden propuesta le faltan listing y divisa del precio; la antigüedad del snapshot no se valida.
- **A1.** El informe de riesgo se rompe para siempre con un solo hueco en los snapshots diarios.
- **A5.** Las reversiones no son point-in-time.
- **A6.** El append de auditoría no va en la misma transacción que la fila de negocio.
- **L2.** Un precio duplicado bloquea la valoración.
- **L5.** El token de EODHD va en la URL y puede filtrarse en excepciones.
- **B3–B6, B11.** Backtesting: no se vincula el intent al contexto de evaluación; los fallos abortan la ejecución en lugar de rechazar el intent; los huecos en la curva se descartan en silencio; el manifiesto guardado está incompleto.

**Calidad y deuda**
- Más de 500 líneas: `PortfolioViewModel` (1360), `PortfolioDatabase` (960, con reglas de negocio en los DAOs), `BacktestExecutionEngine` (785; `run` ≈494 líneas), `PaperBroker` (742), `PortfolioScreen` (714; un composable de 617), `PortfolioPerformance` (570).
- `PreTradeRiskEvaluator.evaluate` tiene unas 316 líneas.
- Cuatro mappers Entity→LedgerEvent duplicados.
- La lógica de reversión está repetida tres veces; los transportes de FX y el calendario EODHD, dos.
- Hay dos implementaciones de métricas de drawdown con signo opuesto.
- Las entidades Room llegan a la UI.
- `System.currentTimeMillis()` se usa directamente en unos 18 sitios.
- La regex de divisa está copiada 48 veces.

**Testing**
- 641 tests y sin mocks: se usan fakes, lo cual es un buen modelo.
- No hay builders compartidos ni `testFixtures`.
- Abuso de `@Test(expected=IAE)`.
- La suite de UI de Compose está entera con `@Ignore`.
- Sin tests: el ViewModel, `BacktestExperimentRunner`, el validador de snapshots y el worker de riesgo.
- Los dos tests instrumentados no se ejecutan en ningún workflow.

**Backlog**
- 22 issues abiertos y 33 cerrados, sin épicas ni sub-issues.
- La prioridad va en el título (`[P0]`, `[P1]`); la etiqueta P1 no existe.
- Issues abiertos con el trabajo ya hecho: #31, #20, #21, #25, #26 y parte de #15, #16 y #17.

---

## Evaluación de viabilidad

**Cómo se ha construido**
- Todo el repositorio se ha escrito en **6 días**: 357 commits entre el 04/12 y el 09/12, unos 200 PRs, unas 14k líneas de código de producción y 641 tests.
- La amplitud es enorme y la validación escasa:
  - no hay validación manual en dispositivo;
  - la suite de UI está desactivada;
  - el gate de riesgo está implementado pero sin conectar;
  - los docs son changelogs de PR.
- **La infraestructura va muy por delante del valor de producto.**
  - Lo construido: ledger, FX, paper broker, backtesting con walk-forward y auditoría.
  - Lo que falta: **no existe ni una estrategia ni una señal real**. Tampoco importación de extractos del broker ni copia de seguridad del ledger.

**Viabilidad por área**

| Área | Viabilidad | Comentario |
|---|---|---|
| Ledger multicartera y multicuenta, coste medio, FX, TWR/MWR | **Alta**, hecha en su mayor parte | Faltan eventos de dividendo, split, interés y retención, y la política de redondeo por divisa. El IRPF usa FIFO por lotes, no coste medio. **Fiscalidad fuera de alcance** por decisión del 09/12: se documenta que el coste medio no es coste fiscal. |
| Datos EOD (acciones + ETC de metales) | **Media-alta, con coste** | Los planes gratuitos no bastan. EODHD cuesta unos 20 USD/mes, pero la PoC comparativa no se ha cerrado y la cobertura europea no está validada; las cotizaciones paper solo cubren XNAS y XNYS. Solo EOD; el intradía no es realista en este diseño. |
| Riesgo y límites | **Alta** técnicamente | El código está, pero desconectado (R1). Es trabajo de integración, no de diseño. |
| Backtesting | **Alta** técnicamente, **baja usabilidad en Android** | Investigar estrategias en un móvil no es práctico (datasets, iteración). `:core:domain` ya es JVM puro, así que un módulo `:tools:backtest-cli` (JVM, escritorio) da un entorno de investigación casi gratis. |
| Señales y estrategias | **Incierta** (la parte de más riesgo de todo el proyecto) | Nada implementado ni evaluado: no hay algoritmo estadístico, ni inferencia (IC, significación, multiple testing), ni calibración; véase E11. Batir al benchmark con datos EOD minoristas y costes reales es improbable. Lo realista para «gestión asistida»: reglas de asignación y rebalanceo, aportaciones periódicas, alertas de riesgo, concentración, drawdown y valoración, validadas con backtest frente a comprar y mantener. |
| Paper trading supervisado | **Alta** | Hecho en buena parte. Le falta el gate de riesgo y el aislamiento paper/real (P1). |
| Ejecución real | **Baja con el diseño actual** | Trade Republic **no tiene API oficial de trading**; el propio BROKERS.md prohíbe el scraping. La opción realista es IBKR (TWS o Client Portal API, cuenta vía IBKR Ireland), pero **necesita un gateway siempre encendido**, que no cabe en una app Android local-first. **Alternativa viable y de valor inmediato:** orden preparada y aprobada en AportIQ, ejecución manual en el broker, e importación del extracto (CSV) con reconciliación contra el ledger. |
| Ejecución programada y notificaciones | **Media** | WorkManager no garantiza la hora; ya ha roto el informe de riesgo (A1). Sirve para un ciclo EOD diario tolerante a huecos, no para nada sensible al tiempo. |
| Autonomía | **No viable a medio plazo** | Depende de la ejecución real y de evidencia prolongada. Se queda diferida. |
| Seguridad de los datos | **Riesgo alto hoy** | Local-first con `allowBackup=false`: **si se pierde el móvil, se pierde el ledger**. Para una herramienta financiera hace falta exportar e importar una copia cifrada antes de cualquier uso real. |

**Conclusión**
- Viable y valioso como **gestor de carteras privado con análisis, riesgo, paper y ejecución asistida manual**.
- La ejecución real automatizada y la autonomía no son viables con Trade Republic ni con una arquitectura solo-Android. Hay que tratarlas como una decisión aparte (broker con API + componente siempre encendido) y no como la siguiente fase natural.
- Antes de seguir ampliando hace falta una fase de **consolidación**: integridad, proceso y deuda.

## Evaluación del stack y modernización

**¿Se había evaluado?** No formalmente.
- Solo existe el cierre de Dependabot #39 (AGP 9.5.3), con este motivo: AGP 9 exige Gradle 9.6 o superior, Kotlin integrado (retirar `org.jetbrains.kotlin.android`) y una migración coordinada.
- DEPENDABOT.md está desfasado: dice que no hay wrapper.
- #104 (Gradle 9.9.3) y #107 (Compose BOM 2026.12) fallan porque se suben de forma aislada sobre AGP 8.13.

| Componente | Actual | Estable a 12/2026 | Recomendación |
|---|---|---|---|
| AGP | 8.13.2 | **9.5.x** (9.6 en preview) | **Migrar** a 9.5.x: Kotlin integrado, DSL nueva, retirar el plugin kotlin-android, revisar el plugin de Compose. |
| Gradle | 8.14.3 | 9.9.x (AGP 9.5 exige 9.6 o superior) | Migrar **junto con** AGP 9.5. |
| Kotlin / KSP | 2.5.0 / 2.3.15 | Al día | Mantener. Con AGP 9.5, comprobar que Kotlin 2.5 como KGP es compatible con el Kotlin integrado (el KGP por defecto de AGP 9.5 es 2.2.10; 9.6 pasa a 2.4.20). |
| Compose BOM | 2025.10.01 | 2026.12.00 | Migrar tras AGP 9 (probablemente requiere compileSdk 37). |
| compile/target SDK | 36 | 37 (AGP 9.5 soporta hasta 37) | Subir compileSdk a 37. targetSdk a 37 cuando aplique. |
| Room | 2.8.5 | Room **3.0.x** estable desde 07/2026: paquete nuevo `androidx.room3`, solo async y orientado a KMP | **No migrar ahora.** Room 2.8 sigue siendo válido. Reevaluarlo solo si se decide ir a KMP o a escritorio. Migrar ya obligaría a reescribir los DAO sin beneficio inmediato. |
| JSON / codecs | `org.json` con codecs a mano | — | Pasar a **kotlinx.serialization** con JSON canónico. Elimina el problema de orden de claves en la aprobación (R3) y unas 10 clases codec. |
| DI | Manual dentro del ViewModel | — | Raíz de composición manual (`AppContainer`) + `ViewModelProvider.Factory`. Hilt o Koin no compensan con 3 módulos y un solo usuario. Se hace dentro de E3. |
| Tests | JUnit4 en todo | — | JUnit5 + **propiedades (kotest-property o jqwik)** en `:core:domain` para los invariantes del ledger, FX y returns. JUnit4 se queda en los módulos Android (Robolectric). |
| JDK | 17 (CI con 21) | — | Toolchain 17 fija con foojay. Pasar a 21 junto con AGP 9 si no hay bloqueos. |

Se hace como **una sola épica coordinada (E9 · Modernización del stack)**, en un PR propio después de E1 y **antes** de E3. E3 reescribe la UI de Compose y los build files, y hacerlo sobre AGP 8 obligaría a repetirlo.

## Hoja de ruta revisada (sustituye a las fases 0–7 de ROADMAP.md)

| Fase | Contenido | Épica |
|---|---|---|
| **0. Toma de control** | Entorno, PRs abiertos, GitHub (ramas, ruleset, etiquetas), backlog, PR A (docs/reglas) y PR B (CI/calidad) | E2 |
| **1. Integridad** | Bugs críticos de la auditoría (gate de riesgo, aislamiento paper/real, fingerprint, FX histórico…) | E1 |
| **2. Modernización** | AGP 9.5 + Gradle 9.9 + Kotlin integrado + Compose BOM 2026.12 + SDK 37 + kotlinx.serialization + JUnit5/propiedades en domain | E9 |
| **3. Consolidación** | DRY/SOLID (ViewModel, DAOs, motores), **copia de seguridad cifrada exportable**, validación manual en dispositivo, UI tests reactivados | E3 + E2 |
| **4. Producto útil** | Ejecución manual asistida; importación de extractos de Trade Republic y reconciliación; dividendos, splits e intereses; informes. **Sin cálculos fiscales** (decisión del 09/12: solo gestión; el coste medio no es coste fiscal) | E10 + E8 |
| **5. Estrategias** | `:tools:backtest-cli` en JVM; bases de comparación; módulo de inferencia (bootstrap, PSR/DSR, SPA); candidatas para batir al mercado evaluadas con el criterio fijado de antemano; solo las aprobadas pasan a señal → riesgo → paper | E4 + E11 |
| **Transversal** | Investigación de brokers: Trade Republic primero, después alternativas o complementos | E12 |
| **6. Decisión go/no-go ejecución real** | Con la evidencia de E12: broker con API, componente siempre encendido y costes. Hasta entonces, ejecución manual asistida | Diferida (#29) |
| **7. Autonomía** | Diferida sin fecha | Diferida (#30) |

---
