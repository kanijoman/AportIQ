# Informes y rentabilidad (para Claude)

Rentabilidad TWR/MWR, benchmarks, snapshots diarios, informes periódicos con CSV e informe de riesgo de cartera; la valoración, el P&L y el FX contable están en [PORTFOLIOS.md](PORTFOLIOS.md), los límites preoperación en [RISK.md](RISK.md) y las métricas de backtesting en [BACKTESTING.md](BACKTESTING.md).

## Mapa del documento
- Principios -> qué responde un informe y qué no afirma
- Rentabilidad -> TWR y MWR: convenciones, precisión y uso
- Benchmarks -> selección versionada por composición y comparación con la cartera
- Snapshots diarios -> captura point-in-time, procedencia e inmutabilidad
- Informe periódico -> informe por cartera, colección global y CSV
- Informe de riesgo -> volatilidad, drawdown, concentración y requisitos del histórico
- Límites conocidos -> bugs y huecos abiertos

## Principios
- Objetivo: saber si el resultado se explica por la estrategia o por el mercado, con comparaciones netas en fechas y moneda coherentes; sin afirmar causalidad ni alfa.
- Aportaciones y retiradas no son rentabilidad. Los traspasos entre cuentas no son flujos del propietario.
- Todo informe se calcula sobre snapshots completos y verificables; si falta un dato, el informe (o su sección) no se presenta. Nunca hay métricas parciales.
- Sin fiscalidad: no se calculan ganancias patrimoniales, retenciones ni rendimientos a efectos de IRPF ([PORTFOLIOS.md](PORTFOLIOS.md)).
- Instancia monousuario: todas las carteras son del mismo propietario; el informe global no consolida porque las monedas base pueden diferir, no por permisos.

## Rentabilidad
Código: `core/domain/src/main/kotlin/com/aportiq/core/domain/PortfolioReturns.kt` (`PortfolioReturnsCalculator`).
- Entradas en una única moneda (la base de la cartera); el FX se resuelve antes ([PORTFOLIOS.md](PORTFOLIOS.md)).
- **TWR** (`calculateTwr`): enlaza subperiodos entre valoraciones; factor = (valor final − flujo externo del subperiodo) / valor inicial, es decir, el flujo se considera al final del subperiodo. Requisitos: ≥ 2 valoraciones, instantes crecientes, sin flujo antes de la primera, patrimonio inicial de cada subperiodo > 0, flujo ≤ valor final. Cada factor se redondea a escala 16 `HALF_EVEN`; el producto acumulado usa `MathContext.DECIMAL128`, así que la precisión no crece con el número de subperiodos.
- En la app, el flujo de cada subperiodo es la diferencia entre los `externalFlowsBase` acumulados de dos snapshots consecutivos (depósitos y retiradas convertidos al FX de su fecha).
- **MWR** (`calculateMwr`): XIRR anualizado desde la perspectiva del propietario (depósitos negativos; retiradas y valor terminal positivos), días reales / 365. Exige exactamente un cambio de signo; los flujos del mismo instante se agregan; resolución por bisección en `Double` sobre ln(1 + tasa) tras normalizar importes: el intervalo se acota para que el exponente nunca desborde, así que resuelve horizontes de décadas y ventanas cortas con rentabilidad anualizada enorme (sin umbral mínimo de ventana: una ventana corta puede anualizar a una cifra enorme y por eso el resumen siempre nombra la ventana). El informe periódico lo calcula (`PeriodicReportMwr`) con el patrimonio inicial como inversión en el instante de inicio, los flujos del propietario posteriores al inicio y el patrimonio final como valor terminal; los flujos de `ExternalCashFlowsBase` llevan su instante exacto y se convierten con el FX de su propio evento (misma regla que `externalFlowsBase` del snapshot, con los eventos revertidos fuera). Sin flujos (`externalFlows` nulo, p. ej. falta el FX de un evento) o con una serie sin solución única el informe lleva `MwrOutcome.Unavailable` con el motivo, nunca una aproximación. El resumen lo muestra como «MWR (anualizada)» con la ventana en días; el CSV lleva la fila `return,mwr` solo si existe.
- Rentabilidades como fracción decimal (`0.05` = 5 %).
- **Cobertura** (`ReturnsCoverage`, #300): nº de valoraciones, tramo y hueco máximo entre ellas; el informe periódico la lleva junto al TWR (`returnsCoverage`) y el resumen de la app la muestra («Base del TWR: …»).

## Benchmarks
Código: `core/domain/src/main/kotlin/com/aportiq/core/domain/BenchmarkSelectionPolicy.kt`, `BenchmarkReporting.kt`.
- Selección (`BenchmarkSelectionPolicySelector.select`) a partir de exposiciones y una `BenchmarkSelectionPolicy` inmutable (id, versión, moneda base, horizonte `SHORT_TERM`/`MEDIUM_TERM`/`LONG_TERM`, taxonomía, referencias).
- Cada `BenchmarkExposure` aporta clase `aportiq-1`, base geográfica explícita (`LISTING_MARKET`, `ISSUER_DOMICILE`, `REVENUE_EXPOSURE`, `COMMODITY_MARKET`, `CASH_CURRENCY_AREA`, `USER_DEFINED`), región, fuente e instante de conocimiento de la geografía, moneda de cotización y valor en moneda base. Nada se infiere.
- Salvo `CASH`, cada exposición exige `VerifiedAssetClassification` del mismo instrumento, conocida y efectiva en el instante de selección; `CASH` no admite clasificación de instrumento.
- Emparejamiento exacto por (clase, base geográfica, región, moneda) con referencias del mismo horizonte; sin fallback a índice global, otra moneda, otro horizonte ni a un ETF por replicar un índice. Una exposición sin referencia invalida toda la selección.
- `BenchmarkReference` guarda un `seriesId` neutral al proveedor y la variante `PRICE_RETURN`/`TOTAL_RETURN`/`NET_RETURN`. Disponibilidad, licencia y equivalencia de metodología de la serie se verifican aparte (#78).
- Pesos = valor de las exposiciones de cada referencia / total; suman exactamente 1 (el residuo de redondeo va al mayor componente). La selección se fija al inicio del periodo comparado.
- Versión de `BenchmarkDefinition` = `versión de política@instante-huella`, con huella SHA-256 de política, exposiciones, clasificaciones, referencias y pesos: un cambio de composición crea otra identidad y no altera comparaciones pasadas.
- Composición (`BenchmarkCompositeCalculator`): retorno de cada periodo = suma ponderada de los retornos de sus componentes (pesos objetivo constantes en cada periodo); exige observación de todos los componentes en todos los periodos.
- Comparación (`BenchmarkComparisonCalculator`): los finales de periodo del benchmark deben coincidir con cada valoración de la cartera; `excessReturn` = TWR − rentabilidad acumulada del benchmark (diferencia aritmética, no atribución).
- Comparabilidad: misma moneda base y mismas fechas; no comparar una cartera en EUR con un índice en USD sin explicar el efecto divisa. Efectivo y metales necesitan referencias propias; no se asigna rentabilidad cero al efectivo.
- Estado en la app: no hay series de índice verificadas persistidas, así que el informe muestra el benchmark como «no disponible».

## Snapshots diarios
Código: `app/src/main/java/com/aportiq/app/PortfolioRiskSnapshotCapture.kt`, `PortfolioRiskSnapshotWork.kt`; `core/data/src/main/kotlin/com/aportiq/core/data/PortfolioValuationSnapshotProvenance.kt`, `PortfolioPerformanceSnapshotCodec.kt`; tabla `portfolio_valuation_snapshots`.
- Trabajo periódico único `portfolio-risk-daily-snapshot` (WorkManager, 24 h con flex de 6 h, `KEEP`, backoff exponencial, sin requisito de red), registrado en `AportIqApplication`. Best-effort: no es un reloj exacto ni un cierre de mercado.
- Un snapshot por cartera y fecha de calendario UTC (índice único); incluye fines de semana y festivos. Una fecha capturada no se sobrescribe.
- Datos: ledger real; precios RAW de EODHD observados y recibidos antes del instante de valoración, con antigüedad ≤ 7 días; FX recibido hasta ese instante ([PORTFOLIOS.md](PORTFOLIOS.md)).
- Cada posición debe tener una clasificación verificada conocida y efectiva en el instante de valoración. Si falta precio, FX o clasificación, o el patrimonio no es positivo, se omite la cartera entera: no hay snapshot parcial ni relleno posterior.
- Contenido: totales reconciliados (patrimonio = valor de mercado + efectivo), flujos externos acumulados, versión de política FX, instantes de valoración y captura, antigüedad máxima y payload versionado `APORTIQ-PERFORMANCE-V1` con importes `BigDecimal`, exposiciones por instrumento/listing, efectivo por moneda, precios y FX usados (fuente, tipo, observado/recibido). Agregado y payload se guardan en una transacción y se validan con `CompletePortfolioValuationSnapshotValidator`.
- Procedencia: `provenanceDigest` = SHA-256 de cartera, instante, eventos del ledger con fecha efectiva ≤ valoración y payload. Se recalcula al construir cada informe; si un evento retroactivo cambia ese ledger, el snapshot deja de ser verificable y el informe se bloquea. No hay recaptura.

## Informe periódico
Código: `core/domain/src/main/kotlin/com/aportiq/core/domain/PortfolioPeriodicReport.kt`; uso en `app/src/main/java/com/aportiq/app/PortfolioViewModel.kt`.
- Por cartera (`PortfolioPeriodicReportCalculator`): ≥ 2 snapshots cuyos instantes coinciden con los límites del periodo; en la app el periodo va del primer al último snapshot disponible, tras verificar el digest de todos.
- Contenido: patrimonio inicial y final, TWR, flujos externos netos por moneda original, comisiones de BUY/SELL por moneda original, recuento y detalle de operaciones del periodo. Los traspasos aparecen como operaciones, no como flujos. Un evento y su reversión se excluyen ambos, pero solo si la reversión ocurrió hasta el fin del periodo (point-in-time): una reversión posterior deja el original en las cifras, como en las valoraciones.
- No se convierten ni suman importes de monedas distintas sin FX explícito; flujos y comisiones no se comparan con el patrimonio en moneda base.
- Secciones opcionales: benchmark (mismo periodo, moneda y TWR) y riesgo (mismo periodo y moneda). En la app el riesgo se adjunta solo si el informe de riesgo se puede calcular; si no, figura como no disponible.
- Global (`PortfolioPeriodicReportCollectionCalculator`): colección de informes independientes con las mismas fechas UTC de inicio y fin, ordenados por `portfolioId`. La app usa las fechas UTC comunes a todas las carteras (WorkManager captura cada cartera con segundos de diferencia; cada una conserva sus instantes reales). Menos de dos fechas comunes o una cartera sin snapshots → rechazo del informe global completo. No consolida patrimonio ni flujos.
- CSV (`PortfolioPeriodicReportCsvExporter`): columnas `portfolio_id, portfolio_name, base_currency, period_start_epoch_ms, period_end_epoch_ms, section, metric, currency, occurred_at_epoch_ms, detail, value`; secciones `equity`, `return`, `cash_flow`, `cost`, `operations`, `operation`, `benchmark`, `risk`. Sin total global. Se escribe en la caché privada de la app y se comparte con el selector estándar de Android (`FileProvider`); no se sube a ningún servicio.

## Informe de riesgo
Código: `core/domain/src/main/kotlin/com/aportiq/core/domain/PortfolioRiskMetrics.kt` (`PortfolioRiskMetricsCalculator`, `PortfolioRiskReportCalculator`), `PortfolioRiskReportBuilder.kt`.
- Serie diaria del informe de riesgo: se usa el último snapshot de cada día UTC (los de varias capturas el mismo día se colapsan), opcionalmente limitado a los últimos `windowDays` días. Los días sin captura (doze, móvil apagado) se aceptan y se informan en `missingDailyObservations`; la rentabilidad que cruza un hueco se escala por la raíz de los periodos transcurridos (`periodsSincePrevious`) antes de calcular la volatilidad, de modo que no se cuenta como un movimiento de un solo día; el drawdown usa la serie sin inventar observaciones. Hacen falta ≥ 3 días distintos. La app anualiza con 365 periodos/año (días naturales) y muestra los días sin snapshot en el resumen.
- Requisitos del histórico (`PortfolioRiskReportBuilder`): ≥ 3 snapshots; misma moneda base y versión de política FX; instantes crecientes y no posteriores al instante de conocimiento; desgloses de posiciones y efectivo que reconcilian con los totales; una observación RAW por listing mantenida, recibida antes de la valoración y con antigüedad ≤ máximo; FX directo o inverso fresco para cada moneda con exposición no nula (un FX histórico usado para contabilizar operaciones antiguas no basta).
- Volatilidad anualizada: desviación estándar **muestral** de los retornos de subperiodo ajustados por flujos (mismo factor que TWR) × √`periodsPerYear`. Se calcula en `Double`; las agregaciones monetarias, en `BigDecimal`.
- Drawdown máximo: mayor caída desde un máximo del índice de riqueza enlazado (fracción positiva, `DECIMAL128`), con fechas de máximo, valle y recuperación (primera valoración posterior que iguala el máximo). Sin recuperación en la muestra → fecha y duración nulas; sin caída → fechas nulas.
- Concentración (último snapshot): pesos e HHI (suma de pesos al cuadrado) por activo (varias listings del mismo instrumento cuentan como un activo), por clase verificada y por moneda de cotización (listings separadas). El efectivo entra como exposición explícita de clase `CASH` por moneda; un instrumento no puede clasificarse `CASH`.
- Clasificaciones: conocidas en el instante del informe y efectivas en la última valoración.
- En la app: `periodsPerYear = 365` (histórico diario de calendario) y el último snapshot debe tener ≤ 36 h. Con menos de 3 snapshots se muestra «histórico insuficiente»; cualquier fallo de validación muestra la causa y ninguna métrica.
- Interpretación: describe la muestra; no predice pérdidas ni calcula VaR/CVaR, beta o correlación. Porcentajes como fracción (`0.2` = 20 %).

## Límites conocidos
- Dividendos registrados como `DEPOSIT` cuentan como aportación del propietario y distorsionan TWR y riesgo (#261).
- Un evento retroactivo invalida los snapshots afectados sin forma de recapturarlos.
- Paper y real no se distinguen en los informes (#202).
- Drawdown de cartera positivo frente a drawdown de backtest negativo (#243).
