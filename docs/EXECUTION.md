# Ejecución y ciclo de órdenes (para Claude)

Cómo se proponen, aprueban y ejecutan órdenes hoy (solo paper) y cuál es el siguiente paso decidido; el contrato de broker está en [BROKERS.md](BROKERS.md), los controles en [RISK.md](RISK.md), el ledger en [PORTFOLIOS.md](PORTFOLIOS.md) y los datos de mercado en [DATA_SOURCES.md](DATA_SOURCES.md).

## Mapa del documento

- Etapas y decisión vigente -> paper hoy, ejecución manual asistida a continuación, real por API diferida
- Flujo paper -> propuesta, aprobación humana, envío, persistencia y sincronización con el ledger
- Simulador PaperBroker -> tipos de orden, cotización, liquidez, costes, reservas e idempotencia
- Política de ejecución paper -> supuestos por defecto y dónde se guardan
- Cotizaciones EODHD retrasadas -> cobertura, validaciones y calendario de sesión
- Sesión paper y reconciliación -> una sesión por cartera/cuenta, semilla desde el ledger y bloqueo ante descuadres
- Persistencia y recuperación -> tablas Room, snapshot-first y replay idempotente
- Auditoría -> eventos registrados y cobertura pendiente
- Ejecución manual asistida -> flujo decidido para operar con el broker real sin API
- Reglas para ejecución real -> requisitos que debe cumplir cualquier vía real futura
- Límites conocidos -> bugs abiertos y supuestos no modelados

## Etapas y decisión vigente

1. **Research**: señales sin órdenes ([STRATEGY.md](STRATEGY.md)); no hay estrategia implementada.
2. **Paper** (implementado): simulación local con aprobación humana, sin conectividad con brokers reales.
3. **Manual asistida** (decidida el 09/12/2026, no implementada): orden aprobada en AportIQ → ejecución manual en el broker → importación del extracto → conciliación.
4. **Real por API** (diferida, #29): pendiente de la investigación de brokers ([BROKERS.md](BROKERS.md)); Trade Republic, el broker del usuario, no tiene API oficial de trading.
5. **Autonomía limitada** (fuera de alcance, #30): solo tras decisión documentada, pruebas y revisión de seguridad.

## Flujo paper

Código en `app/src/main/java/com/aportiq/app/PortfolioViewModel.kt`, `app/src/main/java/com/aportiq/app/PaperTradingSession.kt` y `core/data/src/main/kotlin/com/aportiq/core/data/PaperTradingRepository.kt`.

- **Estimación**: las propuestas pendientes muestran su coste esperado (`PaperOrderEstimator`, la misma aritmética de costes que el gate: comisión fija + comisión proporcional sobre el importe con slippage + slippage), a precio límite o ask/bid de la cotización en caché; informativa.
- **Propuesta**: MARKET o LIMIT sobre el listing seleccionado, en su moneda de negociación, siempre GTC, con `clientOrderId` UUID. Se guarda como `PENDING` con el payload exacto de la orden; no envía nada.
- **Control de riesgo** (#288): «Aprobar» primero evalúa la propuesta (`app/src/main/java/com/aportiq/app/PaperProposalRiskGate.kt`, entradas de `PreTradeInputsReader.kt`): perfil activo, kill switch, valoración point-in-time, snapshots, cotización paper, FX y liquidez; origen `MANUAL`. Registra la decisión siempre; si rechaza, muestra los motivos (`PreTradeDecisionText`) y la propuesta sigue `PENDING` para reintentar tras corregir la causa. Evaluación, aprobación y envío van de uno en uno (`PaperProposalRiskGate.evaluateThen`, un `Mutex`): dos aprobaciones no leen la misma exposición, la segunda ve la orden de la primera. Detalle en [RISK.md](RISK.md).
- **Aprobación**: exige propuesta `PENDING` y que la **última decisión preoperación** de esa propuesta sea `APPROVED`, sobre el SHA-256 de su payload exacto y de hace como mucho 5 minutos (`PaperTradingRepository.approveProposal`, #294); la comprobación y el cambio de estado son una transacción Room (`TransactionRunner`), así que ninguna decisión se cuela entre ambos. Sin ella no se aprueba ni se envía. Marca `APPROVED` (aprobador fijo `local-user`: la instancia es monousuario, sin identidades) y envía en el mismo paso. Rechazar marca `REJECTED` y nunca ejecuta.
- **Envío** (`submitApprovedProposalToBroker`): exige `APPROVED`, payload idéntico al aprobado, cuenta/instrumento/listing/moneda coherentes y un broker con `paperTrading=true` y `liveTrading=false`. Consulta antes por `clientOrderId` y reutiliza la orden si ya existe (recuperación, sin riesgo nuevo); una orden **nueva** exige además una decisión que la siga autorizando, así que una aprobación antigua o anterior a #294 no llega al broker sin evaluarse otra vez.
- **Persistencia**: si el broker acepta, se guarda primero el snapshot del simulador y después la orden y sus fills; cada fill se escribe junto con su evento de ledger (`paper-fill-<executionId>`, `PaperExecutionLedgerMapper`) en una misma transacción Room.
- Si el simulador rechaza, la propuesta queda `APPROVED` y puede reintentarse mientras no tenga orden persistida; el reintento pasa otra vez por el control de riesgo.
- Las órdenes LIMIT en reposo se procesan a petición contra una cotización nueva del mismo listing; si la cotización es de otro listing, falla (sin cotización en caché no se ejecuta nada). Las órdenes abiertas se pueden cancelar.

## Simulador PaperBroker

`PaperBroker` (`core/domain/src/main/kotlin/com/aportiq/core/domain/PaperBroker.kt`) implementa `BrokerPort` sin HTTP, URL ni credenciales; `providerId = aportiq-paper`, `paperTrading=true`, `liveTrading=false`.

- MARKET y LIMIT; STOP y replace se rechazan como `UNSUPPORTED_OPERATION`. Cantidades fraccionarias admitidas.
- Mercados en allowlist explícita (la app usa `XNAS`, `XNYS`); la moneda de la orden debe ser la de la cuenta (cuenta monodivisa).
- Cotización inyectada (`PaperMarketQuote`): bid/ask, liquidez por lado, mercado, moneda, timestamp, sesión abierta y cierre. Se rechaza si falta, es futura, obsoleta, anterior a la última vista, de otro mercado/moneda, con ask < bid o con la sesión cerrada.
- BUY contra ask y SELL contra bid con slippage adverso en pb; un LIMIT nunca ejecuta peor que su límite.
- Liquidez por snapshot de cotización compartida entre todas las órdenes y consumida una sola vez.
- Comisión fija + proporcional por fill. Las compras incorporan la comisión al coste medio, igual que el ledger.
- Fills parciales; MARKET e IOC cancelan el remanente; FOK se rechaza si no se llena completo; DAY expira con el cierre de sesión de la última cotización (incluye cierres anticipados); GTC permanece abierta.
- Reservas: BUY LIMIT abiertas reservan efectivo y SELL abiertas reservan cantidad; se liberan al cancelar o expirar. El cálculo vive en `PaperOrderReservations` (dominio) y lo comparten el simulador y la guarda preoperación.
- `clientOrderId` idempotente por cuenta; el mismo ID con otro payload es `IDEMPOTENCY_CONFLICT`.
- Liquidación inmediata; sin latencia, cola, impacto de mercado, impuestos, custodia, FX ni settlement diferido.

## Política de ejecución paper

- `PaperExecutionPolicy`: antigüedad máxima de cotización, slippage (pb), comisión fija y tasa proporcional.
- Por defecto (`app/src/main/java/com/aportiq/app/PortfolioViewModel.kt`): 20 min, 10 pb, 0 y 0,10 %. Se muestra en pantalla.
- Se guarda en SharedPreferences con `PaperExecutionPolicyStore` (`app/src/main/java/com/aportiq/app/PaperExecutionPolicyStore.kt`), que valida antigüedad entre 1 s y 1 h, slippage < 10 000 pb y tasa entre 0 y 1.
- Son supuestos de simulación, no costes reales del broker.

## Cotizaciones EODHD retrasadas

- `EodhdPaperQuoteProvider` (`core/data/src/main/kotlin/com/aportiq/core/data/EodhdPaperQuoteProvider.kt`) usa `/api/us-quote-delayed` ([documentación](https://eodhd.com/financial-apis/live-v2-for-us-stocks-extended-quotes-2025)).
- Cobertura: solo listings `XNAS`/`XNYS` en USD con mapping EODHD `US` verificado; nada de Europa, metales, FX ni otros MIC.
- Valida símbolo, MIC y moneda; bid/ask y tamaños positivos sin spread cruzado; timestamps no futuros, dentro de la antigüedad máxima y dentro de la sesión.
- La sesión viene de `EodhdPaperSessionCalendar` (`core/data/src/main/kotlin/com/aportiq/core/data/EodhdPaperSessionCalendar.kt`), con festivos y cierres anticipados del proveedor más overrides oficiales del usuario (por MIC, los mismos que aplica la sincronización EOD); sin ventana autoritativa, falla. No deduce horarios del reloj del teléfono.
- Datos retrasados e indicativos; la liquidez simulada se limita a los tamaños bid/ask.
- `MutablePaperMarketDataSource` (`app/src/main/java/com/aportiq/app/MutablePaperMarketDataSource.kt`) guarda la cotización con su listing (no admite cotizaciones sin él); cambiar de instrumento, listing o cartera invalida la anterior.

## Sesión paper y reconciliación

`PaperTradingRuntime` (`app/src/main/java/com/aportiq/app/PaperTradingRuntime.kt`) mantiene una sesión por (cartera, cuenta de broker) durante la vida del proceso.

- La cuenta debe estar enlazada a una sola cartera.
- La semilla del simulador se proyecta desde el ledger de esa cuenta: debe ser monodivisa y con un único listing por instrumento.
- Antes de devolver la sesión se exige igualdad exacta de efectivo y posiciones entre simulador y ledger; un movimiento manual no reflejado bloquea nuevas operaciones en lugar de ajustar saldos.
- Con snapshot paper persistido, la app bloquea operaciones manuales y transferencias sobre esa cuenta, y correcciones de transferencias en esa cartera.

## Persistencia y recuperación

- Room (`core/data/src/main/kotlin/com/aportiq/core/data/PortfolioDatabase.kt`): `paper_trading_state` (snapshot por cuenta, codec JSON v1 con decimales como texto en `app/src/main/java/com/aportiq/app/PaperBrokerStateCodec.kt`), `paper_order_proposals`, `paper_order_records` y `paper_execution_records` (migración 5→6).
- El snapshot incluye saldos, posiciones, solicitudes idempotentes, órdenes, ejecuciones, reservas, cierres de sesión, últimas cotizaciones y liquidez consumida.
- Snapshot-first + replay: tras reiniciar, `recoverLedgerFromRestoredState` correlaciona cada orden del snapshot con su propuesta aprobada por `clientOrderId` y reproduce sus fills de forma idempotente. Una orden en Room ausente del snapshot bloquea la sesión.
- Si el proceso muere antes de guardar el snapshot no hay orden durable; la propuesta aprobada se reintenta con la misma clave.

## Auditoría

- `ExecutionAuditEvent` (`core/domain/src/main/kotlin/com/aportiq/core/domain/ExecutionAuditEvent.kt`): hechos estructurados (IDs de correlación, cartera, cuenta, propuesta, orden y ejecución; tipo; resultado; instante; secuencia por cartera; códigos de motivo; versión de perfil de riesgo). Sin payloads libres para no persistir credenciales ni datos sensibles.
- Tabla `execution_audit_events` (migración 6→7), append-only con secuencia contigua por cartera; `ExecutionAuditRepository` (`core/data/src/main/kotlin/com/aportiq/core/data/ExecutionAuditRepository.kt`).
- Se registran: propuesta creada, aprobada y rechazada; envío aceptado, rechazado o incierto; fill sincronizado.
- El vocabulario incluye riesgo, cancelación, llamadas externas, conciliación y kill switch, pero esos eventos no se emiten todavía.

## Ejecución manual asistida

Decisión del 09/12/2026 para operar con dinero real sin API de broker:

1. AportIQ genera la orden y el usuario la aprueba (con los controles de riesgo del gate preoperación).
2. El usuario la ejecuta a mano en su broker (Trade Republic).
3. Se importa el extracto del broker al ledger como eventos idempotentes con procedencia (#257, #258).
4. Se concilia extracto ↔ ledger y se muestran discrepancias, sin ajustar saldos en silencio (#259).

Nada de esto está implementado. AportIQ nunca transmite órdenes al broker en este modo.

## Reglas para ejecución real

- Aprobación humana obligatoria, ligada a la versión exacta de la orden y con caducidad ante cambios materiales (#17, #246). La pantalla debe mostrar cartera, instrumento, lado, cantidad, tipo, límite, precio observado, costes y FX estimados, impacto y resultado de los controles.
- Rechazo o timeout nunca ejecutan. Cada orden tiene ID interno estable y clave idempotente; ante resultado incierto se consulta por `clientOrderId` antes de reintentar.
- Aceptación por el broker ≠ ejecución; cada fill parcial es un evento de ledger independiente; reconciliar siempre.
- Paper y real aislados (#202): una cuenta es `REAL` o `PAPER` y solo las `PAPER` aceptan propuestas y sesiones paper (`proposeOrder` y `PaperTradingRuntime.sessionFor` lo exigen); los eventos `PAPER` no entran en el ledger real. La guarda preoperación mide una propuesta paper con lo que tiene la cuenta `PAPER` (efectivo y unidades), el equity y la historia de pérdidas de la cartera real (ensayo contra el capital real); valorar el libro paper por separado queda en el backlog. Credenciales y endpoints aislados al llegar un broker real.

## Límites conocidos

- Los fills paper se escriben en el mismo ledger y cuentas que los movimientos reales; no existe modo de cuenta PAPER/REAL y entran en valoraciones e informes (#202).
- La aprobación va ligada a la cotización y a los costes con que se evaluó (`DecisionBasis`, #246): una orden nueva solo llega al simulador si el precio medio actual está dentro de la guarda del perfil y los costes no cambiaron (`PaperTradingSession` pasa un proveedor del mercado vigente a `PaperTradingRepository.submitApprovedProposalToBroker`, que lo lee tras la última consulta a Room y justo antes del broker; la denegación sube como `DecisionDeniedException` y la UI la traduce con `ApprovalDenialText`); además caduca por tiempo (5 min). Como «Aprobar» evalúa y envía en el mismo paso, la comprobación protege sobre todo los reintentos y los cambios de política entre ambos. Cartera, instrumento, lado y cantidad no cambian sin cambiar el payload, que ya liga la decisión.
- La propuesta, el rechazo y el fill se auditan en la misma transacción que su fila de negocio (#214): si el append de auditoría falla, no queda nada persistido, y la secuencia se lee y se usa dentro de la transacción. El envío al broker se audita después de la llamada, porque el broker queda fuera de la transacción. Cancelaciones, recuperaciones y conciliaciones no se auditan.
- Broker en memoria, snapshot Room y ledger no son una única transacción física; el replay cubre el corte entre snapshot y sincronización.
- La app solo crea órdenes GTC y no invoca `expireDayOrders`.
- Falta la validación manual en dispositivo (#232).
