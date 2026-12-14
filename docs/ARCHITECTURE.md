# Arquitectura (para Claude)

Cómo está construido AportIQ hoy: módulos, mapa de código, persistencia, ledger y flujos de datos; las reglas de negocio viven en [PORTFOLIOS](PORTFOLIOS.md), [RISK](RISK.md), [EXECUTION](EXECUTION.md), [BACKTESTING](BACKTESTING.md), [REPORTING](REPORTING.md) y [DATA_SOURCES](DATA_SOURCES.md); entorno y CI en [OPERATIONS](OPERATIONS.md).

## Mapa del documento

- Modelo de instancia y principios -> qué es la app y qué fronteras no se cruzan
- Stack -> versiones fijadas y dónde se declaran
- Módulos y dependencias -> `:app`, `:core:domain`, `:core:data` y dirección de dependencias
- Mapa de código -> qué fichero hace qué, agrupado por área
- Persistencia Room -> las tres bases, versiones, migraciones y semántica point-in-time
- Ledger y contabilidad -> invariantes del ledger, cuentas, transferencias y correcciones
- Flujos de datos -> precios, FX, valoración/snapshots, paper e informes
- Composición y concurrencia -> DI manual, singletons, workers e hilos
- Modelo canónico de mercado -> instrument, listing, mapping, observaciones y calendario
- Límites conocidos -> deuda y huecos con issue

## Modelo de instancia y principios

- App Android local-first, monousuario por instalación; un propietario gestiona varias carteras y varias cuentas de broker por cartera. Sin servidor, multi-tenancy, roles ni invitaciones.
- El ledger es la fuente de verdad: efectivo, posiciones y coste medio se reconstruyen desde eventos append-only.
- Señal, riesgo y ejecución separados: una estrategia nunca envía órdenes ni salta el riesgo; el broker no modifica la cartera, los fills alimentan el ledger.
- Solo existe ejecución paper (simulador local). No hay adaptador de broker real; la ejecución real es manual-asistida fuera de la app (ver [BROKERS](BROKERS.md) y [DECISIONS](DECISIONS.md)).
- Dinero y cantidades en `BigDecimal`; instantes en epoch millis UTC; zona IANA explícita por listing.
- Fail closed: un dato ausente, obsoleto, ambiguo o inconsistente bloquea la operación en lugar de degradarla.

## Stack

- Kotlin 2.5.0, AGP 8.13.2, Gradle 8.14.9 (wrapper), KSP 2.3.15, Compose BOM 2025.10.01, Room 2.8.5, WorkManager 2.12.0, Play App Update 2.1.0, Robolectric 4.18.1, JUnit4.
- compile/target SDK 36, minSdk 26; bytecode y toolchain JDK 17. Ejecutar los tests Gradle requiere JDK 21 (ver [OPERATIONS](OPERATIONS.md)).
- Versiones en `gradle/libs.versions.toml`; módulos en `settings.gradle.kts`. Sin versiones dinámicas.
- Calidad: detekt 2.0.0-alpha.8 (aplicado en la raíz), Kover 0.9.9 (agregado en la raíz) y Android lint con baseline; foojay aprovisiona el toolchain.

## Módulos y dependencias

| Módulo | Tipo | Contenido | Depende de |
|---|---|---|---|
| `:core:domain` | Kotlin/JVM puro (`core/domain/build.gradle.kts`) | contabilidad, valoración, FX, riesgo, paper broker, backtesting, informes, contrato de señales | nada (solo JUnit en test) |
| `:core:data` | Android library (`core/data/build.gradle.kts`) | Room, repositorios, adaptadores HTTP de proveedores, codecs | `:core:domain`; expone Room como `api` |
| `:app` | Android application (`app/build.gradle.kts`) | Activity, Compose, ViewModel, workers, credenciales, runtime paper | `:core:domain`, `:core:data`, WorkManager, Compose |

- Dirección única `app -> data -> domain`. `:core:domain` no importa Android ni Room; la lógica financiera nueva va allí, con TDD.
- `tools/data-provider-poc/` es un arnés Python aislado para la PoC de proveedores (#5); no forma parte del build Gradle.

## Mapa de código

Rutas relativas a `core/domain/src/main/kotlin/com/aportiq/core/domain/`, `core/data/src/main/kotlin/com/aportiq/core/data/` y `app/src/main/java/com/aportiq/app/`.

| Área | `:core:domain` | `:core:data` | `:app` |
|---|---|---|---|
| Ledger y contabilidad | `Accounting.kt` (`LedgerEvent`, `LedgerProjector`, `Position`) | `PortfolioDatabase.kt` (entidades, `PortfolioDao`, migraciones), `PortfolioRepository.kt`, `LedgerTransferPairValidator.kt`, `PortfolioDataMappers.kt` | `PortfolioOperationUseCase.kt` |
| Instrumentos, listings, clasificación | `InstrumentReference.kt`, `AssetClassExposure.kt`, `VerifiedAssetClassificationValidation.kt` | `PortfolioDatabase.kt`, `PortfolioDataMappers.kt` | — |
| Precios de mercado | `PortfolioPerformance.kt` (`MarketPriceObservation`, `MarketSessionOverride`), `MarketPriceSelection.kt`, `AverageDailyTradedValue.kt` | `MarketPriceObservationStore.kt`, `MarketPriceObservationSync.kt`, `ListingMarketPriceSyncTargetResolver.kt`, `EodhdMarketPriceProvider.kt`, `EodhdMarketPriceSyncUseCase.kt`, `UrlConnectionTextHttpClient.kt`, `SecretRedaction.kt` | `EodhdMarketPriceWorker.kt`, `EodhdCredentialStore.kt` |
| FX | `PortfolioPerformance.kt` (`FxObservation`, `FxRateSelectionPolicy`) | `EcbFxProvider.kt`, `EcbReferencePublication.kt` (incluye `EcbFxSync`), `DailyFxRateProvider.kt` (Frankfurter y fallback), `FxObservationStore.kt` | `EcbFxWork.kt` |
| Valoración y snapshots | `PortfolioPerformance.kt`, `PortfolioValuationSnapshot.kt` | `PortfolioPerformanceSnapshotCodec.kt`, `PortfolioValuationSnapshotProvenance.kt` | `PortfolioRiskSnapshotCapture.kt`, `PortfolioRiskSnapshotWork.kt` |
| Riesgo | `RiskProfile.kt`, `RiskProfileResolver.kt`, `PreTradeRiskEvaluator.kt`, `PreTradeRiskRules.kt`, `PreTradeStateBuilder.kt`, `AportIqRiskPolicy.kt`, `KillSwitchChange.kt`, `PreTradeDecisionRecord.kt`, `DecisionBasis.kt`, `PortfolioRiskMetrics.kt`, `PortfolioRiskReportBuilder.kt` | `RiskProfileStore.kt`, `KillSwitchStore.kt`, `PreTradeDecisionStore.kt` | `RiskProfileForm.kt`, `RiskProfileSection.kt`, `PaperProposalRiskGate.kt`, `PreTradeInputsReader.kt`, `PreTradeDecisionText.kt`; informe de riesgo en `PortfolioViewModel.kt` |
| Paper y ejecución | `BrokerPort.kt`, `PaperBroker.kt`, `PaperOrderReservations.kt`, `PaperOrderEstimator.kt`, `PaperOrderExposureEstimator.kt`, `CurrencyScale.kt`, `ExecutionAuditEvent.kt` | `PaperTradingRepository.kt`, `DecisionDeniedException.kt`, `PortfolioBackup.kt`, `TransactionRunner.kt`, `PaperExecutionLedgerMapper.kt`, `ExecutionAuditRepository.kt`, `EodhdPaperQuoteProvider.kt`, `EodhdPaperSessionCalendar.kt` | `PaperTradingRuntime.kt`, `PaperTradingSession.kt`, `PaperBrokerPersistence.kt`, `PaperBrokerStateCodec.kt`, `PaperExecutionPolicyStore.kt`, `MutablePaperMarketDataSource.kt` |
| Backtesting | `BacktestExecutionEngine.kt`, `BacktestRejections.kt`, `BacktestDatasetIntegrity.kt`, `BacktestWalkForwardPlanner.kt`, `BacktestWalkForwardEvaluator.kt`, `BacktestRiskMetrics.kt`, `BacktestEquityCurveSampler.kt` | `BacktestExperimentRunner.kt`, `BacktestExperimentDao.kt`, `BacktestDatasetDao.kt`, `BacktestExperimentPayloadCodec.kt`, `BacktestWalkForwardEvaluationDao.kt`, `BacktestWalkForwardEvaluationPayloadCodec.kt`, `BacktestWalkForwardEvaluationStore.kt` | — |
| Informes | `PortfolioReturns.kt`, `ReturnsCoverage.kt`, `ExternalCashFlowsBase.kt`, `PeriodicReportMwr.kt`, `BackupCodec.kt`, `PortfolioPeriodicReport.kt`, `BenchmarkReporting.kt`, `BenchmarkSelectionPolicy.kt` | — | exportación CSV en `PortfolioViewModel.kt` |
| Contrato de estrategia | `StrategySignal.kt` | — | — |
| UI y arranque | — | — | `MainActivity.kt`, `ContextHeader.kt`, `ContextText.kt`, `OperationKind.kt`, `FirstUseGuide.kt`, `SplashHold.kt`, `OperationOutcomeText.kt`, `AboutDialog.kt`, `AboutText.kt`, `AppUpdateController.kt`, `AppUpdateText.kt`, `PlayUpdateGateway.kt`, `UpdateBanner.kt`, `PortfolioScreen.kt` (cabecera y barra de navegación), `AppTab.kt` y una pestaña por fichero (`PortfolioTab.kt`, `OperationsTab.kt`, `PaperTab.kt`, `ReturnsCoverageText.kt`, `MwrText.kt`, `BackupController.kt`, `BackupSection.kt`, `ApprovalDenialText.kt`, `DecisionStatusLine.kt` (resultado y caducidad de los controles; costes estimados), `PaperProposalEstimates.kt`, `PaperEstimateText.kt`, `RiskTab.kt`, `ReportsTab.kt`) con sus secciones (`PortfolioSections.kt`, `InstrumentsSection.kt`, `MarketSettingsForms.kt`, `OperationForm.kt`, `FormFields.kt`), tema y componentes (`AportIqTheme.kt`, `UiComponents.kt`), formateador es-ES (`UiFormat.kt`), filas etiqueta/valor de los resúmenes (`SummaryRows.kt`), `PortfolioViewModel.kt`, `PortfolioSummaryText.kt` (textos de resumen y `runCatchingCancellable`), `AportIqApplication.kt` |

- Existen solo en dominio/datos y pruebas, sin UI ni flujo productivo: contrato de señales, backtesting y walk-forward, selección y comparación de benchmarks.

## Persistencia Room

| Fichero | Clase | Versión | Contenido |
|---|---|---|---|
| `aportiq.db` | `PortfolioDatabase` en `core/data/src/main/kotlin/com/aportiq/core/data/PortfolioDatabase.kt` | 15 | carteras, cuentas con modo `REAL`/`PAPER`, instrumentos, clasificaciones, listings, mappings, ledger, snapshots de valoración, estado/propuestas/órdenes/ejecuciones paper, auditoría de ejecución, experimentos, datasets y evaluaciones walk-forward de backtest, perfiles de riesgo versionados, registro del kill switch, decisiones preoperación |
| `aportiq-market-prices.db` | `MarketPriceObservationDatabase` en `core/data/src/main/kotlin/com/aportiq/core/data/MarketPriceObservationStore.kt` | 4 | `market_price_observations` (con `volume` desde v4), `market_session_overrides` |
| `aportiq-fx.db` | `FxObservationDatabase` en `core/data/src/main/kotlin/com/aportiq/core/data/FxObservationStore.kt` | 1 | `fx_observations` |

- Migraciones explícitas y no destructivas. `PortfolioDatabase`: 1→2 atribución por cuenta en `ledger_events` (filas antiguas como `LEGACY_UNATTRIBUTED`, sin inferir cuenta), 2→3 `listings`, `provider_instrument_mappings` y `listingId` en el ledger, 3→4 clasificaciones, 4→5 snapshots de valoración, 5→6 estado y órdenes paper, 6→7 auditoría de ejecución, 7→8 experimentos de backtest, 8→9 datasets de backtest, 9→10 evaluaciones walk-forward, 10→11 `risk_profiles` (`RiskProfileStore.kt`), 11→12 `kill_switch_changes` (`KillSwitchStore.kt`), 12→13 `pre_trade_decisions` (`PreTradeDecisionStore.kt`), 13→14 modo de cuenta (`BrokerAccounts.kt`), 14→15 cotización y costes de cada decisión preoperación (`PreTradeDecisionStore.kt`, #246; las anteriores quedan sin base). La lista única `PORTFOLIO_DATABASE_MIGRATIONS` la usan la app y los tests de migración. Precios: 1→2 añade `listingId`, 2→3 overrides de sesión, 3→4 `volume` (lista única `MARKET_PRICE_DATABASE_MIGRATIONS`).
- Las tres bases declaran `exportSchema = true` hacia `core/data/schemas/`, con los esquemas comprometidos: `PortfolioDatabase` 1–7 y 9–15 (la v8 nunca existió aparte: nació y se superó en el commit que fue de 7 a 9), precios v1–v4 y FX v1. `RoomSchemaMigrationTest` migra cada esquema exportado a la última versión con la lista única de migraciones y Room valida el resultado (los esquemas se sirven a los tests como assets). `docs_consistency.py` exige el de la versión vigente de cada base. CI publica los esquemas generados como artefacto.
- Observaciones de precio y FX append-only con revisiones: la clave incluye `receivedAtEpochMillis`; repetir un valor idéntico es no-op y un valor distinto para el mismo instante de mercado se guarda como revisión.
- Consultas point-in-time: solo devuelven observaciones con `observedAt <= asOf` y `receivedAt <= asOf`, la última revisión recibida hasta ese instante y dentro de la antigüedad máxima pedida.
- Las escrituras del ledger se validan dentro de una transacción Room (existencia, moneda, pertenencia de cuenta, compensaciones y proyección completa) antes de insertar; si algo falla no se persiste nada.

## Ledger y contabilidad

- Tipos: `DEPOSIT`, `WITHDRAWAL`, `BUY`, `SELL`, `TRANSFER_OUT`, `TRANSFER_IN`. Atribución: `ACCOUNT`, `PORTFOLIO` o `LEGACY_UNATTRIBUTED` (solo datos migrados; las escrituras nuevas no pueden usarla).
- Orden contable: fecha efectiva y, en empate, orden de inserción (`rowid`); nunca por ID.
- `DEPOSIT`/`WITHDRAWAL` solo mueven efectivo. `BUY`/`SELL` exigen cuenta vinculada, instrumento, cantidad y precio positivos; el efectivo debe cuadrar exactamente con bruto ± comisión.
- Posiciones por listing (o por instrumento en eventos históricos sin listing); el P&L mantiene el coste separado por cuenta de broker. `Position.averageCost` a 16 decimales `HALF_EVEN`; la liquidación total elimina el residuo exacto.
- Correcciones: nuevo evento con `reversesEventId` que repite los campos económicos del original; no se compensa dos veces ni se compensa una compensación; se rechaza si el historial resultante deja efectivo o posiciones inválidos. El original nunca se modifica.
- Transferencias internas: una operación transaccional (`appendTransfer`) con dos patas, mismo `transferId`, dos cuentas distintas de la misma cartera, misma moneda, importe y fecha. Se corrigen con una pareja inversa (`reversesTransferId`), una sola vez y solo si la cuenta receptora conserva saldo. Sin transferencias entre carteras ni con FX.
- Conciliación por divisa: consolidado = suma de cuentas + nivel cartera + legado.
- Cada cartera tiene una cuenta reservada «Manual», creada de forma idempotente.
- Reglas contables, costes y FX de operaciones: [PORTFOLIOS](PORTFOLIOS.md). Valoración y rentabilidad: [REPORTING](REPORTING.md).

## Flujos de datos

- **Precios EOD:** `EodhdMarketPriceWorker` o el botón manual -> `EodhdMarketPriceSyncUseCase` resuelve listings activos con mapping EODHD verificado -> `MarketPriceObservationSync` (hasta 3 intentos si el fallo es reintentable) -> `EodhdMarketPriceProvider` -> validación del lote completo -> inserción atómica.
- **FX:** `EcbFxSyncWorker` -> `EcbFxSync` con `FallbackFxRateProvider(ECB, Frankfurter)` -> `FxObservationRepository`.
- **Valoración y snapshots:** ledger + precios `RAW` + FX elegibles en el instante -> `PortfolioPerformanceCalculator`; `PortfolioRiskSnapshotWorker` guarda un snapshot completo por cartera y día UTC con su procedencia codificada; si falta un insumo se omite (nunca snapshot parcial ni relleno con datos posteriores).
- **Paper:** propuesta -> aprobación persistida -> `PaperTradingSession` -> `PaperBroker` con la última cotización bid/ask retrasada (`EodhdPaperQuoteProvider`, caché en proceso) -> ejecución y evento de ledger en una transacción Room (`PaperExecutionLedgerMapper`) -> snapshot del simulador en `paper_trading_state`. La propuesta, el rechazo y el fill se confirman junto con su registro de auditoría en una única transacción Room; la secuencia de auditoría se asigna dentro de ella (#214).
- **Informes:** periódicos por cartera y globales, informe de riesgo a partir de snapshots y CSV compartido con `FileProvider` (`app/src/main/res/xml/file_paths.xml`).
- **Señal -> riesgo -> orden:** el contrato existe en dominio, pero ninguna estrategia está integrada (#269).

## Composición y concurrencia

- Sin framework de DI. `PortfolioViewModel` (`AndroidViewModel`) es la raíz de composición de la UI: obtiene las bases con `get(context)` y construye repositorios, proveedores, runtime paper y casos de uso. Los workers construyen sus dependencias en `doWork()` y exponen lambdas `internal` para sustituirlas en tests.
- Una sola `MainActivity` con Compose (`PortfolioScreen`, barra inferior de 5 pestañas); el estado se publica como `StateFlow` y el de los formularios sobrevive a rotación y muerte de proceso con `rememberSaveable`.
- `AportIqApplication` programa al arrancar tres trabajos periódicos únicos (`KEEP`, 24 h con flex de 6 h, backoff exponencial): FX y precios EOD (ambos con red `CONNECTED`) y snapshot diario de riesgo. WorkManager no garantiza ejecutar a la hora de cierre.
- Bases Room como singletons por proceso. HTTP bloqueante (`HttpURLConnection`) despachado a `Dispatchers.IO`; nada de red en el hilo principal.
- El tiempo se lee de `System.currentTimeMillis()` o de lambdas `now` inyectables; falta un `Clock` común (#234).

## Modelo canónico de mercado

- **Instrument** (`instruments`): identidad económica; el ticker no es clave global.
- **Listing** (`listings`): instrumento en un venue con MIC, símbolo local, moneda de negociación, zona IANA, calendario, estado y vigencia. Un instrumento puede tener varios.
- **ProviderInstrumentMapping** (`provider_instrument_mappings`): símbolo y exchange del proveedor por listing, con estado, vigencia y método de verificación. Como máximo un mapping verificado y vigente por listing y proveedor; la ambigüedad falla cerrado.
- **MarketPriceObservation**: listing, moneda, precio, `basis` (`UNKNOWN` nunca se persiste), `source`, `observedAt` (cierre efectivo de la sesión) y `receivedAt`. Hoy solo se persiste el cierre `RAW`, no OHLCV.
- **FxObservation**: par, tasa (unidades de moneda cotizada por unidad de base), `rateType` (`REFERENCE`, `MID`, `BID`, `ASK`, `EXECUTION`), `source`, `observedAt`, `receivedAt`.
- **MarketSessionOverride**: cierre total, cierre anticipado o suspensión por mercado y fecha, con enlace al boletín del operador; prevalece sobre el calendario del proveedor. La clave del mercado es siempre su MIC (4 caracteres, p. ej. `XNYS`), igual en el camino EOD y en el paper; el listing aporta el MIC al target de sincronización.
- Acciones corporativas: solo modeladas en datasets de backtesting; el ledger aún no registra dividendos ni splits (#261).

## Límites conocidos

- `PortfolioViewModel.kt` (1348 líneas), `PortfolioDatabase.kt` (989) concentran demasiadas responsabilidades, con reglas de negocio dentro de DAO (#234, #235).
- UI y repositorios aún intercambian entidades Room en lugar de tipos de dominio (#240).
- Paper y real no tienen un modo de cuenta explícito que los aísle en datos e informes (#202).
- Historia (stack candidato previo y evolución de Foundation): [historia de ARCHITECTURE](evaluaciones/2026-12-09_historia-architecture.md).
