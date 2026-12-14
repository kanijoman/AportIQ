# Riesgo y guardas (para Claude)

Perfiles de riesgo, evaluación preoperación, clasificación de activos y política fail-closed; las métricas de riesgo de cartera están en [REPORTING.md](REPORTING.md), el ciclo de órdenes y la aprobación en [EXECUTION.md](EXECUTION.md), el ledger en [PORTFOLIOS.md](PORTFOLIOS.md) y las señales en [STRATEGY.md](STRATEGY.md).

## Mapa del documento
- Principios -> capa de riesgo independiente, precedencia y qué no puede hacer una estrategia
- Perfiles de riesgo -> `RiskGuardrails`, `RiskProfile`, validación, resolución y snapshot inmutable
- Entradas desde datos reales -> `PreTradeStateBuilder`: coste, pérdida estimada, exposición proyectada, pérdida del día y drawdown
- Evaluación preoperación -> `PreTradeRiskEvaluator`: contrato de entrada, guardas y motivos de rechazo
- Clasificación de activos -> taxonomía `aportiq-1`, procedencia verificada y bitemporalidad
- Fail-closed -> qué bloquea y qué no
- Riesgo de cartera -> dónde se calculan volatilidad, drawdown y concentración
- Aprobación humana y kill switch -> estado actual
- Límites conocidos -> huecos y bugs abiertos que afectan al riesgo

## Principios
- El riesgo es una capa propia, pura y obligatoria: una estrategia no reduce, omite ni reconfigura límites y nunca habla con un broker (CLAUDE.md, regla 4).
- Precedencia: guardas globales → perfil de cartera/estrategia (solo puede endurecer) → objetivos de estrategia (beneficio, horizonte, salida), que no son límites ni autorizaciones.
- Un objetivo de beneficio más alto no relaja presupuesto, exposición, pérdida diaria ni drawdown. «Conservador/equilibrado/agresivo» no tienen significado cuantitativo: no hay valores por defecto.
- `APPROVED` del evaluador solo significa «esta capa no detectó infracción con los datos recibidos»; no crea, reserva ni envía órdenes ni sustituye la aprobación humana.
- Porcentajes como fracción `BigDecimal` (`0.01` = 1 %), desviaciones en puntos básicos, duraciones en milisegundos.

## Perfiles de riesgo
Código: `core/domain/src/main/kotlin/com/aportiq/core/domain/RiskProfile.kt`, `RiskProfileResolver.kt`.
- `RiskGuardrails` (globales): `maxRiskPerTradePct`, `maxOrderExposurePct`, `maxInstrumentExposurePct`, `maxPortfolioExposurePct`, `maxDailyLossPct`, `maxDrawdownPct`, `maxDataAgeMillis`, `maxPriceDeviationBps`, `maxOrdersPerWindow`, `orderWindowMillis`.
- `RiskProfile`: los mismos límites + `profileId`, `version`, `status` (`DRAFT`/`ACTIVE`/`DISABLED`), `portfolioId`, `strategyId?`, `baseCurrency`, `profitTargetPct?`, `profitTargetNetOfCosts`.
- `RiskProfileValidator.validate` (lanza `RiskProfileValidationException`):
  - exige guardas globales y perfil `ACTIVE`; IDs no vacíos, versión > 0, moneda `[A-Z]{3}`;
  - fracciones en (0, 1]; `maxDataAgeMillis` y `orderWindowMillis` > 0; desviación ≥ 0; `maxOrdersPerWindow` > 0;
  - ningún límite del perfil supera el global; la ventana de órdenes debe ser **igual** a la global;
  - el objetivo de beneficio se evalúa neto de costes estimados (`profitTargetNetOfCosts = true` obligatorio).
- `RiskProfileResolver.resolve`: perfil de la estrategia si existe; si no, el de cartera (`strategyId = null`). Sin candidato o con más de uno → rechazo; un override de estrategia no válido bloquea en vez de caer al de cartera.
- `RiskProfileSnapshot`: perfil + guardas + instante + políticas opcionales (`exposureGuardrails`, `marketQualityGuardrails`, `assetClassExposureGuardrails`). Inmutable; viaja dentro de `PreTradeDecision` para auditar qué política se aplicó. Convención: cambiar un perfil crea una versión nueva, nunca reescribe la usada en decisiones anteriores.
- Política global (`core/domain/src/main/kotlin/com/aportiq/core/domain/AportIqRiskPolicy.kt`, `aportiq-risk-policy-1`): constantes versionadas en código que el perfil solo puede endurecer (DECISIONS, #290); `AportIqRiskPolicy.snapshot` adjunta todas las políticas al perfil.

  | Límite | Valor |
  |---|---|
  | Riesgo por operación / nominal de orden / exposición por instrumento / exposición de cartera | 2 % / 25 % / 30 % / 100 % del patrimonio |
  | Pérdida diaria / drawdown | 5 % / 30 % |
  | Antigüedad máxima de datos | 4 días (valoración EOD con fin de semana y un festivo; la cotización paper tiene su propio límite de 20 min) |
  | Desviación de precio | 100 pb |
  | Órdenes | 10 por día |
  | Exposición por divisa de cotización | 80 % |
  | Calidad de mercado (fuente EODHD) | spread ≤ 50 pb; valor medio diario negociado ≥ 1.000.000 en moneda base |
  | Exposición por clase de activo | 100 % común (límites por clase pendientes, #16) |
- Límites efectivos: el evaluador usa los valores del perfil (ya validados ≤ global); para frescura y desviación de precio aplica explícitamente el mínimo perfil/global.
- Persistencia (`core/data/src/main/kotlin/com/aportiq/core/data/RiskProfileStore.kt`, tabla `risk_profiles`, #286): cada guardado es una versión nueva e inmutable (PK perfil + versión, asignada dentro de la transacción); un perfil `ACTIVE` se valida contra la política global antes de guardarse. `RiskProfileRepository.snapshotFor` resuelve con la versión de cada perfil **vigente en el instante evaluado** (la última registrada hasta entonces, nunca una posterior) y pasa también las desactivadas al resolver: una última versión desactivada bloquea en vez de volver a una activa anterior, y un perfil de estrategia desactivado bloquea esa estrategia en vez de dejar paso al perfil de cartera; sin perfil activo no hay snapshot y no se aprueba nada (fail closed). El formulario lee la última versión, sea cual sea su fecha.
- Formulario (`app/src/main/java/com/aportiq/app/RiskProfileForm.kt` y `RiskProfileSection.kt`): perfil de cartera (`portfolio-<id>`, sin estrategia) en porcentajes, días y órdenes por día; cada campo se comprueba contra su techo global con un mensaje en español; la ventana de órdenes es la global (un día) y no se edita. Sin perfil guardado, el formulario parte de los techos, pero nada se guarda hasta pulsar «Guardar».

## Entradas desde datos reales
Código: `core/domain/src/main/kotlin/com/aportiq/core/domain/PreTradeStateBuilder.kt` (#292). Construye `ProposedOrder`, `PreTradePortfolioState` y `MarketQualitySnapshot` sin rellenar huecos con valores por defecto.
- Orden: valor = cantidad × precio × FX (precio límite, o ask para comprar y bid para vender en una orden de mercado). Costes = comisión fija + proporcional sobre el nominal **con slippage** (como cobra `PaperBroker`; en una venta lo sobrestima) + slippage de la política paper, en moneda base y redondeados hacia arriba. Pérdida estimada: compra = 10 % del valor + costes (`manualOrderAdverseMovePct`, DECISIONS); venta = costes.
- Estado: patrimonio de la valoración point-in-time; efectivo y unidades **de la cuenta paper** (su ledger) **menos lo que reservan sus órdenes abiertas de cualquier listing** (`PaperOrderReservations`, el mismo cálculo del simulador; nunca por debajo de cero), el efectivo redondeado hacia abajo; exposición proyectada tras la orden por instrumento, cartera, divisa de cotización y las 8 clases (sin clase verificada de alguna posición o del instrumento propuesto, el desglose queda ausente y el evaluador rechaza); una compra suma su valor y una venta resta sus unidades **al precio de la valoración** (no lo cobrado), para no mezclar bases; `valuationAsOf` = precio o FX **de valoración** más antiguo usado (`valuationFxDataUsed`: el FX con que se convirtieron operaciones pasadas en su fecha es historia y no envejece la valoración). Valoración y tenencias cortan en el mismo instante: un evento fechado después no cuenta.
- Pérdida del día = referencia (último snapshot diario anterior al día UTC de la evaluación) + flujos externos desde entonces − patrimonio actual, mínimo 0. Drawdown actual = caída del índice de patrimonio ajustado por flujos desde su máximo (depositar no es ganar ni retirar es perder). Sin snapshot anterior al día → `PreTradeInputsUnavailable(RISK_HISTORY_MISSING)` y no hay evaluación (fail closed).
- Calidad de mercado: precio de referencia = medio de la cotización; spread en pb sobre el medio (cotización cruzada → ausente); valor medio diario negociado de #291; instante = el más antiguo de cotización y última sesión.

## Evaluación preoperación
Código: `core/domain/src/main/kotlin/com/aportiq/core/domain/PreTradeRiskEvaluator.kt` (contrato y decisión) y `core/domain/src/main/kotlin/com/aportiq/core/domain/PreTradeRiskRules.kt` (guardas, un objeto por concern: señal, entradas, calidad de mercado, precio, exposición y límites, aplicados en ese orden). Pura y determinista; acumula **todos** los motivos (`PreTradeRejectionReason`), en un orden estable que fija un test de caracterización, y devuelve `APPROVED` solo si no hay ninguno.
- Entradas (`PreTradeEvaluationRequest`): origen (`ProposalOrigin`: `STRATEGY` con su `StrategySignal`, `MANUAL` sin señal y bajo el perfil de cartera; otra combinación → `SIGNAL_ORIGIN_MISMATCH`), `RiskProfileSnapshot`, `ProposedOrder` inerte, `PreTradePortfolioState`, instante, `MarketQualitySnapshot?` y `VerifiedAssetClassification?`.
- Contrato: importes en moneda base ya convertidos con FX validado por el llamador; exposiciones **proyectadas tras la propuesta**; `valuationAsOfEpochMillis` = instante del dato más antiguo usado (incluido FX). El evaluador no reconstruye desde el ledger ni convierte divisas.
- Identidad y vigencia (las comprobaciones de la señal solo existen si hay señal: una propuesta manual omite caducidad, ámbito, lado, divisa y frescura/desviación del precio de referencia de la señal, y se le aplican todos los demás límites): tiempos válidos; perfil válido para el snapshot (`INVALID_RISK_PROFILE`, distinto de una señal inválida); señal válida, no futura ni caducada; cartera/estrategia/instrumento de la señal = perfil/propuesta (`SIGNAL_SCOPE_MISMATCH`); `HOLD` no operable; lado coherente con la señal; `portfolioId` del estado = perfil (`PORTFOLIO_SCOPE_MISMATCH`); moneda base del estado = perfil y moneda de la propuesta = señal (`CURRENCY_MISMATCH`).
- Orden y precio del mismo listing: `ProposedOrder` lleva `listingId`, la divisa del precio límite y `fxRateToBaseCurrency` (1 si es la base); `orderValueBaseCurrency` debe conciliar con cantidad × límite × FX con tolerancia de 0,01 en moneda base, y una orden en moneda base exige FX = 1 (`ORDER_VALUE_MISMATCH`). El último precio del estado declara su listing y divisa, que deben ser los de la orden (`MARKET_DATA_SCOPE_MISMATCH`).
- Operativa: `KILL_SWITCH_ACTIVE`, `MARKET_CLOSED` (`marketOpen` lo aporta el llamador).
- Frescura (mínimo perfil/global): último precio y precio de la señal (`STALE_MARKET_DATA`), valoración (`STALE_PORTFOLIO_VALUATION`), snapshot del perfil de riesgo (`STALE_RISK_SNAPSHOT`), calidad de mercado (`STALE_MARKET_QUALITY_DATA`).
- Precio: desviación en bps del último precio frente a la referencia de la señal y del precio límite frente al último precio (`PRICE_DEVIATION_EXCEEDED`).
- Tamaño (fracción del patrimonio): pérdida estimada de la operación (`TRADE_RISK_LIMIT_EXCEEDED`), nominal de la orden, exposición del instrumento y de la cartera.
- Moneda de cotización: política global `ExposureGuardrails.maxQuoteCurrencyExposurePct`; el estado aporta `projectedExposureByQuoteCurrencyBaseCurrency` y se comprueba la clave `proposal.currency` (moneda del listing, no la base). Política, mapa o clave ausentes, clave mal formada o importe negativo → rechazo. No mide exposición económica real del emisor.
- Clase de activo: política global `AssetClassExposureGuardrails` (un límite común por clase + versión de taxonomía); el estado aporta el desglose **completo** de las 8 clases (omitir una → rechazo); se rechaza si **cualquier** clase supera el límite, no solo la del instrumento propuesto. Exige además la clasificación verificada del instrumento propuesto, válida, conocida y efectiva en el instante de la evaluación (`isKnownAt`/`isEffectiveAt`; su antigüedad no la invalida, es dato de referencia y no una cotización) e `INSTRUMENT_CLASSIFICATION_SCOPE_MISMATCH` si es de otro.
- Pérdidas y frecuencia: pérdida diaria acumulada + pérdida estimada de la propuesta (`DAILY_LOSS_LIMIT_EXCEEDED`), drawdown actual (`DRAWDOWN_LIMIT_EXCEEDED`), órdenes en ventana ≥ máximo (`ORDER_FREQUENCY_LIMIT_EXCEEDED`).
- Efectivo y posición: BUY exige efectivo ≥ nominal + costes estimados (`INSUFFICIENT_CASH`); SELL exige cantidad disponible (`INSUFFICIENT_POSITION`).
- Calidad de mercado: `MarketQualityGuardrails` explícita (no hay política implícita) con `policyId`, versión, `sourceId`, `expectedMarketDataSourceId`, spread máximo y valor medio diario negociado mínimo. `MarketQualitySnapshot` declara proveedor e instante; proveedor distinto del esperado, valores ausentes/negativos u observación futura → rechazo. El valor medio diario negociado sale de `AverageDailyTradedValue` (`core/domain/src/main/kotlin/com/aportiq/core/domain/AverageDailyTradedValue.kt`): media de cierre × volumen de las últimas 20 sesiones RAW conocidas en la evaluación, convertida con el FX vigente; con menos sesiones, alguna sin volumen o huecos de más de 2 días laborables (festivos) entre la más antigua y la más reciente (en la zona del listing) no hay valor y se rechaza: una sesión ausente no es una sesión sin negociación y no puede reducir el divisor (#322).
- Duplicados: `duplicateOpenOrderExists` desconocido → `DUPLICATE_ORDER_STATUS_UNKNOWN`; `true` → `DUPLICATE_ORDER`.
- No implementado: sector, exposición económica (ingresos/geografía), correlación, rotación/turnover, margen, reserva de seguridad, límites por clase concreta, restricciones de sesión más allá de `marketOpen`.

## Clasificación de activos
Código: `core/domain/src/main/kotlin/com/aportiq/core/domain/AssetClassExposure.kt`, `VerifiedAssetClassificationValidation.kt`; persistencia en `core/data/src/main/kotlin/com/aportiq/core/data/PortfolioDatabase.kt` (tabla `instrument_asset_classifications`) y `PortfolioRepository.kt`.
- Taxonomía `aportiq-1` (`ASSET_CLASS_TAXONOMY_VERSION`): `EQUITY`, `FIXED_INCOME`, `COMMODITY`, `CASH`, `REAL_ESTATE`, `FUND`, `DERIVATIVE`, `CRYPTO_ASSET`. Sin `UNKNOWN`/`OTHER`: lo no clasificado no se mete en un cajón para esquivar límites.
- `VerifiedAssetClassification`: `instrumentId`, clase, versión de taxonomía, `sourceId`, `verifiedAtEpochMillis` (cuándo se supo), `verificationMethod`, `evidenceReference?`, `validFrom/validTo` (cuándo es efectiva).
- Métodos (`ClassificationVerificationMethod`): `USER_CONFIRMED` (confirmación manual en la pantalla de cartera, `sourceId = USER_CONFIRMATION`; no es referencia oficial), `OFFICIAL_DOCUMENT` y `PROVIDER_CROSS_CHECK` (exigen evidencia `https://`), `LEGACY_REFERENCE` (valor por defecto del constructor de dominio).
- La UI no deja clasificar un instrumento como `CASH`; el efectivo es una exposición propia.
- `InstrumentEntity.assetType` es texto libre heredado: no prueba la clase y no se migra (sin backfill).
- Escritura (`PortfolioDao.insertVerifiedAssetClassification`): instrumento existente, validación de dominio, rechazo de duplicados idénticos y de clases distintas con el mismo `verifiedAt` y ventanas efectivas solapadas.
- Lectura bitemporal (`PortfolioRepository.assetClassificationAsOf`): conocida en el instante de conocimiento y efectiva en la fecha valorada; gana el `verifiedAt` más reciente; clases distintas empatadas → excepción. Una reclasificación posterior no altera lo que se sabía antes.
- Una confirmación manual es efectiva desde el momento en que se confirma (`validFrom = now`): no clasifica fechas pasadas.

## Fail-closed
- Bloquea (rechazo, nunca valor por defecto): falta de guardas globales, perfil válido, política de moneda/clase/calidad, desglose de exposición, clasificación verificada, datos de mercado o FX; datos futuros, obsoletos, negativos o de otro ámbito; estado de duplicados desconocido.
- No bloquea: la consulta, la contabilidad ni el registro manual de operaciones, que no dependen de un perfil activo.
- Sin perfil `ACTIVE` y guardas completas, ninguna propuesta sale aprobada por esta capa.

## Riesgo de cartera
- Volatilidad, drawdown máximo, concentración (activo, clase, moneda de cotización, HHI) y snapshots diarios point-in-time: [REPORTING.md](REPORTING.md), secciones «Informe de riesgo» y «Snapshots diarios».
- Las métricas describen la muestra; no hay VaR/CVaR, beta ni correlaciones.

## Aprobación humana y kill switch
- Aprobación humana: obligatoria en paper y en real cuando exista, vinculada a la versión exacta de la orden (CLAUDE.md, regla 6). Detalle en [EXECUTION.md](EXECUTION.md).
- Decisión persistida (#294): cada evaluación queda en `pre_trade_decisions` (`core/data/src/main/kotlin/com/aportiq/core/data/PreTradeDecisionStore.kt`, append-only) como `PreTradeDecisionRecord`: propuesta, SHA-256 del payload exacto, origen, estado, motivos en orden, perfil y versión, versión de la política, instante y su **base** (`DecisionBasis`, #246): bid/ask, instante y fuente de la cotización evaluada, la guarda de desviación de precio del perfil y la política de costes de simulación. Antes de enviar una orden nueva al simulador, `PreTradeDecisionRecord.marketDenial` compara esa base con el mercado actual: el precio medio no puede alejarse más de la guarda (`PRICE_MOVED`), los costes no pueden haber cambiado (`COSTS_CHANGED`) y una decisión sin base o sin mercado actual no autoriza (`NO_BASIS`, `NO_CURRENT_MARKET`; falla cerrado). Las decisiones anteriores a #246 no tienen base: se evalúan de nuevo al aprobar. Un rechazo sin evaluación posible (sin perfil activo → `RISK_PROFILE_MISSING`, sin historia → `RISK_HISTORY_MISSING`, payload ilegible → `INVALID_PROPOSAL`) también se registra. Una aprobación solo autoriza ese payload durante `DECISION_VALIDITY_MILLIS` (5 min); cuenta la última decisión, leída en la misma transacción que aprueba. Cada motivo tiene texto en español en la UI (`PreTradeDecisionText`), seguido de su código.
- Kill switch (#293): interruptor **global** persistido como registro append-only (`core/data/src/main/kotlin/com/aportiq/core/data/KillSwitchStore.kt`, tabla `kill_switch_changes`: estado, instante y nota); decide el último cambio y el registro es su auditoría. Nunca activado = inactivo; si no se puede leer, la UI lo muestra activo (fail closed). Se maneja en la sección de riesgo de la UI y alimenta `PreTradePortfolioState.killSwitchActive` (`KILL_SWITCH_ACTIVE`). Los tipos `KILL_SWITCH_ACTIVATED`/`DEACTIVATED` de `ExecutionAuditEvent.kt` (por cartera) no se usan. Disparo automático, pendiente (#16).
- Diseño objetivo: discrepancia de conciliación, datos obsoletos, errores repetidos o pérdida de conectividad suspenden la operativa; reactivar exige acción explícita auditada.

## Límites conocidos
- La pérdida estimada de una compra es un movimiento adverso fijo (10 %), no un modelo de volatilidad; la del día usa snapshots diarios EOD, así que dentro del día solo refleja costes y operaciones registradas.
- La exposición por clase exige clasificación verificada de **todas** las posiciones: una sin clasificar bloquea cualquier propuesta.
- Dos implementaciones de drawdown con signos opuestos: positiva en `PortfolioRiskMetrics.kt`, negativa en `BacktestRiskMetrics.kt` (#243).
- Sin eventos de dividendo/split/interés/retención en el ledger: los dividendos entran como `DEPOSIT` y distorsionan TWR, volatilidad y drawdown (#261).
- Perfil solo de cartera (sin overrides por estrategia en la UI); límites por clase, sector y exposición económica pendientes (#16).
