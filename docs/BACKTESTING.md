# Backtesting y validación (para Claude)

Marco de backtesting reproducible y point-in-time (`:core:domain` + persistencia en `:core:data`); el método de aprobación de estrategias está en [STRATEGY.md](STRATEGY.md), los benchmarks y el TWR en [REPORTING.md](REPORTING.md) y las pruebas en [TESTING.md](TESTING.md).

## Mapa del documento

- Principios -> qué hace y qué no hace el motor, reglas de sesgo y reproducibilidad
- Dataset, manifiesto y huella -> `BacktestDataset`, formatos canónicos v1/v2/v3 y validaciones
- Ejecución point-in-time -> solicitud, intenciones, fill en la primera apertura posterior, liquidez y FX
- Costes y contabilidad de posiciones -> modelo de costes, caja, coste base y P&L realizado
- Acciones corporativas y delisting -> splits, dividendos en efectivo y liquidación terminal
- Universo point-in-time y survivorship -> bases de universo y comprobaciones de pertenencia
- Valoración, curva de equity y métricas -> cierre fail-closed, curva, muestreo y métricas de riesgo
- Walk-forward y benchmark -> planificador de folds, evaluador OOS y resumen
- Persistencia de evidencia -> tablas Room, runner de experimentos y evidencia walk-forward (#200)
- Límites conocidos -> bugs abiertos y supuestos no modelados

## Principios

- Objetivo: medir si una estrategia aporta valor fuera de muestra y después de costes reales. Un resultado histórico no autoriza paper ni real; el criterio de aprobación (DSR, bootstrap, SPA) está en [STRATEGY.md](STRATEGY.md) y todavía no está implementado.
- El motor reproduce intenciones ya generadas (`BacktestTradeIntent`); no ejecuta estrategias, no entrena ni optimiza parámetros. La investigación de estrategias irá en un futuro módulo JVM `:tools:backtest-cli` (no existe aún, #263).
- Sin look-ahead: barras, FX, acciones corporativas, pertenencia al universo y benchmarks llevan instante de disponibilidad y solo se usan si estaban disponibles en el instante de uso.
- Sin survivorship: el resultado declara `survivorshipBiasRisk`; solo un universo `POINT_IN_TIME_MEMBERSHIP` lo pone a `false`.
- Reproducible y determinista: mismo dataset sellado + misma solicitud = mismo resultado; la evidencia persiste dataset, solicitud, resultado, versión de estrategia y fingerprint de configuración.
- Dinero en `BigDecimal` con `MathContext.DECIMAL128`; las métricas de riesgo (volatilidad, Sharpe, Sortino, Calmar) usan `Double`.
- Fail closed: datos ausentes, obsoletos o incoherentes lanzan excepción en lugar de devolver un resultado parcial (salvo las excepciones de *Límites conocidos*).

## Dataset, manifiesto y huella

- Tipos en `core/domain/src/main/kotlin/com/aportiq/core/domain/BacktestExecutionEngine.kt`: `BacktestDataset` = `BacktestDatasetManifest` + `BacktestPriceBar` + `BacktestCorporateAction` + `BacktestUniverseMembership`.
- Manifiesto: `datasetId`, `version`, `providerId`, `universeVersion`, `capturedAtEpochMillis`, `priceBasis` (solo `RAW_OPEN`), `contentFingerprint`, `universeBasis` (por defecto `STATIC_UNVERIFIED`) y ventana de cobertura del universo (inicio y fin juntos o ninguno; fin ≤ captura; obligatoria con base PIT).
- Barra: instrumento, listing, moneda, `openAtEpochMillis`, `availableAtEpochMillis`, precio de apertura RAW y cantidad disponible. No hay precios de cierre.
- `BacktestDatasetIntegrity` (`core/domain/src/main/kotlin/com/aportiq/core/domain/BacktestDatasetIntegrity.kt`): contenido canónico con campos UTF-8 prefijados por longitud, orden estable y decimales normalizados; huella `sha256:<hex>`.
  - Formato `aportiq-backtest-dataset-v1` (solo barras), `v2` (con acciones corporativas) y `v3` (con metadatos de universo); las huellas antiguas no cambian.
  - `seal` escribe la huella en el manifiesto; `verify` la recalcula y compara.
- Validaciones: dataset no vacío; sin barras duplicadas (listing, apertura, instrumento); IDs únicos de acciones y pertenencias; acciones disponibles a más tardar en su fecha efectiva y ligadas a un listing y moneda de las barras; intervalos de pertenencia sin solape; base PIT ⇔ historia de pertenencia no vacía; en PIT, un delisting cierra exactamente el intervalo de pertenencia de su listing.

## Ejecución point-in-time

- `BacktestExecutionEngine.run(dataset, request)` (mismo fichero). `BacktestRunRequest`: `runId`, moneda base, periodo `[start, end]`, caja inicial, intenciones, tipos FX, costes, antigüedad máxima de precio y FX de valoración, antigüedad máxima de FX para acciones corporativas (por defecto la de valoración) y `requirePointInTimeUniverse`.
- Intención: IDs de intención y señal, instrumento, listing, lado BUY/SELL, cantidad positiva y `generatedAtEpochMillis` dentro de `[start, end)`. Todas son órdenes a mercado en la apertura; no hay órdenes limitadas.
- Fill en la primera barra del mismo instrumento y listing con apertura **estrictamente posterior** a la generación y dentro de `[start, end]`; nunca en la barra de la señal. Sin ninguna ejecución (sin barra, deslistado, fuera del universo PIT o sin liquidez) queda en `unfilledIntentIds`; una ejecución parcial va a `fills` y a `partialIntentIds`, nunca a ambas listas; una venta mayor que la posición o una compra sin caja suficiente se rechaza sola en `rejectedIntents` (motivo `INSUFFICIENT_POSITION` / `INSUFFICIENT_CASH`) sin abortar la ejecución, consumir liquidez ni tocar la caja.
- La cantidad disponible de cada barra se comparte entre las intenciones que caen en ella; un fill parcial ejecuta lo disponible, marca la intención como no ejecutada y el remanente no se reprograma.
- Orden dentro de un mismo instante: acciones corporativas (split → dividendo → delisting), cobro de dividendos vencidos y después fills ordenados por apertura, generación e ID.
- FX: `BacktestFxRate` usa la misma convención que `FxObservation` (1 `baseCurrency` = `rate` `quoteCurrency`; un EUR/USD del BCE es `("EUR", "USD", 1.17)`) y el motor convierte en la dirección que necesita, directa o inversa (`unitsOfPerUnit`); se usa el último tipo con observación y disponibilidad ≤ instante del fill. Sin tipo, la ejecución lanza excepción; no se presupone paridad.

## Costes y contabilidad de posiciones

- `BacktestCostModel`: comisión fija, comisión proporcional sobre el nominal en moneda base, spread completo en pb (se cobra la mitad por lado) y slippage en pb.
- Precio de ejecución = apertura × (1 ± (spread/2 + slippage)/10 000), adverso según el lado. `totalCostsBase` acumula comisiones y coste de ejecución (diferencia frente a la apertura × cantidad × FX).
- BUY: la caja baja en nominal + comisión; el coste base sube en lo mismo. SELL: exige posición ≥ cantidad solicitada; libera coste base proporcional y reconoce P&L realizado = nominal − comisión − coste liberado.
- La caja no puede quedar negativa. Inventario por instrumento y listing.

## Acciones corporativas y delisting

- `BacktestStockSplit`: multiplica las unidades mantenidas (el coste base agregado no cambia) y las cantidades pendientes de intenciones generadas antes del split y ejecutadas después.
- `BacktestCashDividend`: derecho bruto sobre las unidades mantenidas justo antes del ex-date (fecha efectiva). Una compra en la apertura del ex-date no lo cobra; una venta en esa apertura lo conserva. FX del ex-date con límite de antigüedad explícito. Pasa a caja en `payableAt`; si es posterior al cierre, entra en el equity pero no en la caja.
- `BacktestDelistingSettlement`: liquida la posición al precio de settlement (con FX PIT), reconoce P&L y deja sin ejecutar las intenciones posteriores sobre ese listing. Sin comisión ni impuestos.
- La valoración exige un precio observado en o después de la última acción corporativa de la posición; no reutiliza precios pre-split ni pre-dividendo.
- Fuera de alcance: fusiones, spin-offs, derechos, liquidación de fracciones, retenciones e impuestos. El proveedor debe entregar precios RAW coherentes con los eventos, nunca series ya ajustadas.

## Universo point-in-time y survivorship

- `BacktestUniverseBasis`: `POINT_IN_TIME_MEMBERSHIP`, `CURRENT_CONSTITUENTS`, `STATIC_UNVERIFIED`. Las dos últimas producen `survivorshipBiasRisk = true`.
- Pertenencia: intervalo `[validFrom, validUntil)` por listing con instante de disponibilidad (`isActiveAndKnownAt`).
- Con base PIT, la cobertura del manifiesto debe incluir todo el periodo pedido; cada intención debe generarse cuando el listing pertenecía al universo y ese hecho ya era conocido. Si la pertenencia termina antes del fill, la intención queda sin ejecutar.
- `requirePointInTimeUniverse = true` hace fallar la ejecución si el dataset no es PIT.

## Valoración, curva de equity y métricas

- Cierre: cada posición abierta se valora con la última apertura disponible a más tardar en `end`, dentro de la antigüedad máxima, posterior a su última acción corporativa y con FX dentro de su antigüedad máxima. Cualquier fallo lanza excepción (sin patrimonio parcial).
- `BacktestRunResult`: fills, intenciones no ejecutadas, caja final, costes totales, posiciones abiertas, P&L realizado y no realizado, valoraciones, equity final (caja + valor de mercado + dividendos por cobrar), P&L total frente a la caja inicial, efectos de acciones corporativas, base de universo, `survivorshipBiasRisk` y curva de equity.
- Curva (`BacktestEquityPoint`, `core/domain/src/main/kotlin/com/aportiq/core/domain/BacktestRiskMetrics.kt`): punto inicial, uno por instante de barra tras aplicar acciones y fills, y punto final; cada punto reconcilia equity = caja + valor de mercado + dividendos por cobrar.
- `BacktestEquityCurveSampler.sampleAt` (`core/domain/src/main/kotlin/com/aportiq/core/domain/BacktestEquityCurveSampler.kt`): muestrea en timestamps explícitos del caller con el último punto conocido; sin interpolar ni extrapolar más allá del último punto; antigüedad máxima de arrastre explícita; marca `carriedForward` y conserva `sourceTimestampEpochMillis`.
- `BacktestRiskMetricsCalculator`: exige ≥ 2 puntos estrictamente cronológicos a intervalos iguales y `periodsPerYear` explícito; tasa libre de riesgo anual explícita (por defecto 0). Calcula retorno total y anualizado, volatilidad anualizada (desviación muestral), Sharpe, Sortino, máximo drawdown y su duración en periodos (del pico a la recuperación, o al último punto si sigue por debajo; 0 si la curva nunca cae), y Calmar. Los ratios con denominador cero son `null`. La curva del motor es irregular: muestrearla antes de calcular.

## Walk-forward y benchmark

- `BacktestWalkForwardPlanner` (`core/domain/src/main/kotlin/com/aportiq/core/domain/BacktestWalkForwardPlanner.kt`): folds cronológicos con ventanas semiabiertas; entrenamiento expansivo desde el inicio; validación y test de duración fija; embargo excluido en ambas fronteras; paso ≥ duración del test (ventanas OOS sin solape); solo se emiten tests completos; el desbordamiento de `Long` falla explícitamente.
- `BacktestWalkForwardEvaluator` (`core/domain/src/main/kotlin/com/aportiq/core/domain/BacktestWalkForwardEvaluator.kt`):
  - Exige `requirePointInTimeUniverse`, dataset PIT con cobertura de todo el periodo, benchmark en la moneda base de la solicitud, caja inicial positiva y una entrada por fold planificado.
  - Intenciones del fold generadas dentro de su test y antes de su último instante; observaciones de benchmark (`PointInTimeBenchmarkReturnObservation`) con fin de periodo igual al fin del test y disponibles a más tardar entonces.
  - Cada fold se ejecuta con el motor de forma independiente, desde la caja inicial y sin arrastrar posiciones ni capital; compara su TWR con el retorno compuesto del benchmark mediante `BenchmarkComparisonCalculator` (`core/domain/src/main/kotlin/com/aportiq/core/domain/BenchmarkReporting.kt`). El exceso es una diferencia aritmética, no atribución de alfa.
  - Resumen: media y mediana del TWR por fold, media de benchmark y de exceso, desviación típica muestral del TWR, número de folds, gaps, contigüidad de tests y duración OOS total. No es una curva continua.
- Responsabilidad del caller: ajustar y seleccionar la estrategia solo con train/validation y generar intenciones solo para el test. El embargo no sustituye el purgado de etiquetas solapadas, que no existe.
- Benchmarks: definición, composición y selección por exposición en [REPORTING.md](REPORTING.md). Las baselines de estrategia (buy & hold, equiponderada con rebalanceo, DCA) forman parte del método acordado en [STRATEGY.md](STRATEGY.md) pero no existen como generadores de intenciones.

## Persistencia de evidencia

- `PortfolioDatabase` (`core/data/src/main/kotlin/com/aportiq/core/data/PortfolioDatabase.kt`) está en v10: `backtest_experiments` (migración 7→8), `backtest_datasets` (8→9) y `backtest_walk_forward_evaluations` (9→10). Las tres tablas son append-only: repetir la misma clave con contenido idéntico es idempotente; con contenido distinto falla sin sobrescribir.
- `BacktestDatasetDao` (`core/data/src/main/kotlin/com/aportiq/core/data/BacktestDatasetDao.kt`): clave (`datasetId`, `datasetVersion`); guarda huella, manifiesto resumido (proveedor, versión de universo, captura, base de precio), contenido canónico completo (columna `canonicalBarsPayload`, que incluye también acciones y pertenencia) y captura.
- `BacktestExperimentDao` (`core/data/src/main/kotlin/com/aportiq/core/data/BacktestExperimentDao.kt`): clave `experimentId`; dataset (ID, versión, huella), estrategia y versión, fingerprint de configuración aportado por el caller (no verificado), solicitud y resultado serializados y `createdAt`; consultas por dataset y por estrategia.
- `BacktestExperimentPayloadCodec` (`core/data/src/main/kotlin/com/aportiq/core/data/BacktestExperimentPayloadCodec.kt`): solo codifica (`aportiq-backtest-request-v4`, `aportiq-backtest-result-v8`); no hay decodificador.
- `BacktestExperimentRunner.runAndPersist` (`core/data/src/main/kotlin/com/aportiq/core/data/BacktestExperimentRunner.kt`): exige un dataset ya sellado (sellar es un paso explícito de publicación del llamador con `BacktestDatasetIntegrity.seal`) y verifica su huella sin re-sellarlo, así que un dataset alterado tras sellarse se rechaza sin persistir nada; después persiste el dataset, ejecuta el motor, comprueba que el resultado referencia la huella y persiste el experimento.
- `BacktestWalkForwardEvaluationStore` (`core/data/src/main/kotlin/com/aportiq/core/data/BacktestWalkForwardEvaluationStore.kt`), con su DAO y el codec `aportiq-walk-forward-evaluation-v1`: persiste la evaluación walk-forward completa (ventanas, resultado tipado por fold, comparación con benchmark, resumen OOS), append-only e idempotente. Exige dataset ya persistido con la misma huella (vía `verify`), universo PIT sin riesgo de survivorship en la evaluación y en cada fold, huella coherente en todos los folds, ventanas train/validation/test dentro de la cobertura del universo y benchmarks alineados con los tests. Conserva evidencia; no demuestra que el caller haya ajustado parámetros solo con train/validation.

## Límites conocidos

- Siguen abortando la ejecución, por ser errores de configuración o de datos y no de la intención: FX ausente en el fill, costes que hacen el precio no positivo y el cierre final sin precio o FX frescos (fail-closed).
- Un punto intermedio de la curva sin precio o FX frescos (o sin precio posterior a la última acción corporativa) no se dibuja y su instante queda en `equityCurveGapAtEpochMillis`; el muestreo puede seguir arrastrando el punto anterior, así que las métricas de riesgo deben consultar esos huecos. No hay aún un umbral de huecos que invalide el resultado.
- El FX del fill no tiene límite de antigüedad (solo lo tienen valoración y acciones corporativas).
- Validación de dataset triplicada (integridad, motor, evaluador) y no idéntica: el motor exige `availableAt == openAt` en cada barra, la integridad solo `availableAt ≤ openAt` (#236).
- No modelado: impuestos, custodia, impacto de mercado, latencia, órdenes limitadas, precios de cierre, revaluación FX de dividendos pendientes ni liquidación de fracciones.
- No implementado: ejecución de estrategias, optimización, purgado, baselines y validación estadística (DSR, bootstrap, SPA): épica #270 (#263–#269).
