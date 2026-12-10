# Carteras, cuentas y ledger (para Claude)

Modelo contable vigente: carteras, cuentas de broker, instrumentos/listings, eventos del ledger, posiciones, efectivo y FX contable; los informes están en [REPORTING.md](REPORTING.md), los límites en [RISK.md](RISK.md), las fuentes de precios y FX en [DATA_SOURCES.md](DATA_SOURCES.md) y la persistencia general en [ARCHITECTURE.md](ARCHITECTURE.md).

## Mapa del documento
- Instancia y alcance -> monousuario, varias carteras y cuentas, sin fiscalidad
- Carteras y cuentas -> entidades, relación cartera↔cuenta y cuenta `MANUAL`
- Instrumentos y listings -> identidad económica, mercado de negociación y mappings de proveedor
- Eventos del ledger -> tipos, signos de importes y validaciones
- Atribución a cuentas -> `ACCOUNT`, `PORTFOLIO`, `LEGACY_UNATTRIBUTED`
- Reversiones y transferencias -> compensación de eventos, transferencias de dos patas y su corrección
- Proyección -> posiciones, coste medio y efectivo por cuenta y consolidado
- Valoración, P&L y FX -> precios RAW, conversión a moneda base y selección FX
- Precisión -> BigDecimal, escalas y política de redondeo pendiente
- Conciliación -> estado actual
- Límites conocidos -> eventos que faltan y bugs abiertos

## Instancia y alcance
- Una instancia por propietario: un único propietario con varias carteras y varias cuentas de broker. Sin usuarios adicionales, invitaciones, carteras compartidas ni roles; no se modelan.
- El ledger es la fuente de verdad: posiciones, coste medio y efectivo se reconstruyen desde eventos; nada se edita en silencio (CLAUDE.md, regla 3).
- **Sin fiscalidad.** AportIQ es solo gestión: no calcula ganancias patrimoniales, retenciones, compensación de pérdidas ni modelos fiscales. **El coste medio no es coste fiscal**: el IRPF español usa lotes FIFO por valor homogéneo, fuera de alcance (decisión 09/12/2026, [DECISIONS.md](DECISIONS.md)).

## Carteras y cuentas
Código: `core/data/src/main/kotlin/com/aportiq/core/data/PortfolioDatabase.kt`, `PortfolioRepository.kt`.
- Cartera (`portfolios`): `id` (UUID), nombre, moneda base ISO de 3 letras y fecha de creación. Es la unidad de consolidación, valoración e informe; no tiene estado ni política de riesgo persistida.
- Cuenta de broker (`broker_accounts`): `id`, `provider`, `displayName`. No guarda credenciales ni números de cuenta reales.
- Relación (`portfolio_broker_accounts`): N:M por clave `(portfolioId, brokerAccountId)`. El esquema permite que una cuenta alimente varias carteras; la UI actual solo crea cuentas dentro de una cartera (`createManualBrokerAccount`, proveedor `MANUAL`, nombre «Manual» reservado).
- Cuenta `MANUAL` implícita: `ensureManualBrokerAccount` crea y vincula `manual-<portfolioId>`; `PortfolioRepository.appendEvent` la asigna a un evento `ACCOUNT` que llega sin cuenta.
- Cada evento valida la pareja exacta `(portfolioId, brokerAccountId)` (clave foránea compuesta y comprobación previa en el DAO). No hay reparto porcentual de una cuenta entre carteras.

## Instrumentos y listings
Código: `core/domain/src/main/kotlin/com/aportiq/core/domain/InstrumentReference.kt`; tablas `instruments`, `listings`, `provider_instrument_mappings`.
- Instrumento = identidad económica (id estable, nombre, tipo, ISIN y emisor opcionales). El ticker y la moneda de negociación pertenecen al listing.
- `Listing`: instrumento, MIC de 4 caracteres, símbolo local, moneda de negociación, zona horaria, calendario, estado (`ACTIVE`/`INACTIVE`/`DELISTED`) y ventana de validez. Un mismo instrumento puede tener varios listings en distintas monedas.
- `ProviderInstrumentMapping`: proveedor, listing, símbolo y exchange del proveedor, ventana de validez y estado (`UNVERIFIED`/`VERIFIED`/`REVOKED`). Solo un mapping `VERIFIED`, con instante y método de verificación, vigente y de un listing negociable es utilizable. No se infiere un símbolo de proveedor a partir del ticker.
- Clasificación de activo: tabla propia, bitemporal y verificada ([RISK.md](RISK.md)). `InstrumentEntity.assetType` y `InstrumentEntity.currency` son campos heredados sin valor canónico.

## Eventos del ledger
Código: `core/domain/src/main/kotlin/com/aportiq/core/domain/Accounting.kt` (`LedgerType`, `LedgerEvent`, `LedgerProjector`); escritura validada en `PortfolioDao.appendValidatedLedgerEvent`.
- Tipos (`LedgerType`): `DEPOSIT`, `WITHDRAWAL`, `BUY`, `SELL`, `TRANSFER_OUT`, `TRANSFER_IN`. No hay más.
- Convención de signos de `cashAmount` (moneda del evento):
  - `DEPOSIT` > 0, `WITHDRAWAL` < 0, sin instrumento, cantidad, precio ni comisión; importe ≠ 0.
  - `BUY`: `cashAmount = −(cantidad × precio + comisión)`.
  - `SELL`: `cashAmount = cantidad × precio − comisión`; la comisión no puede superar el bruto.
  - Comisión ≥ 0; cantidad y precio > 0 en operaciones.
- `BUY`/`SELL` exigen instrumento existente y atribución `ACCOUNT`. Con `listingId`, el listing debe ser del instrumento, estar `ACTIVE` y vigente en la fecha de la operación, y la moneda del evento debe ser su moneda de negociación. Sin `listingId` (compatibilidad heredada) la moneda debe coincidir con la del instrumento; la UI actual siempre exige listing.
- Solo `BUY`/`SELL` pueden llevar listing; solo las transferencias llevan `transferId`/`reversesTransferId`.
- Antes de insertar, el DAO proyecta el ledger completo de la cartera más el evento nuevo; cualquier violación (efectivo o posición insuficientes, moneda distinta, atribución inválida) aborta la escritura.
- Orden: eventos por instante efectivo y, a igual instante, por orden de inserción (`rowid`). Ids únicos.
- Las operaciones paper se escriben en el mismo ledger como `BUY`/`SELL` `ACCOUNT` mediante `PortfolioDao.appendPaperExecutionAndLedger`, solo tras una propuesta aprobada por una persona ([EXECUTION.md](EXECUTION.md)), y solo en cuentas `PAPER`.
- **Modo de cuenta (#202)**: cada cuenta es `REAL` (por defecto) o `PAPER` (`BrokerAccountMode`, columna `broker_accounts.mode`, fijada al crearla). Los eventos de cuentas `PAPER` son el libro simulado: `PortfolioRepository.ledgerEvents` (valoraciones, snapshots, informes y la pantalla) los excluye; solo `ledgerEventsWithPaper` y `ledgerEventsForAccount` los devuelven, para reconstruir la sesión paper y mostrar la cuenta. La migración 13→14 marca `PAPER` las cuentas con estado u órdenes paper y `REAL` el resto. El efectivo inicial de una cuenta `PAPER` se registra con eventos normales sobre esa cuenta.

## Atribución a cuentas
- `ACCOUNT`: el movimiento pertenece a una cuenta vinculada a la cartera. Obligatoria para `BUY`, `SELL` y transferencias.
- `PORTFOLIO`: solo `DEPOSIT`/`WITHDRAWAL`, sin cuenta; efectivo del agregado de la cartera, deliberadamente fuera del saldo conciliable de cualquier cuenta.
- `LEGACY_UNATTRIBUTED`: reservada a filas migradas desde el esquema Room v1 (migración 1→2); el DAO rechaza eventos nuevos con ella. Nunca se asigna cuenta por inferencia; su efectivo se expone aparte (`cashByCurrencyLegacyUnattributed`) y sus posiciones entran en el consolidado sin cuenta.

## Reversiones y transferencias
- Ledger append-only. Un evento ordinario se corrige con otro evento que lo compensa (`reversesEventId`): misma cartera, mismo tipo y campos económicos y de atribución idénticos (moneda, importe, instrumento, listing, cantidad, precio, comisión, cuenta), fecha ≥ original. No se revierte una reversión ni se revierte dos veces. Ambos eventos se excluyen de la proyección. Disponible en dominio y DAO; la UI no lo ofrece.
- Transferencia entre cuentas: dos filas, `TRANSFER_OUT` (importe negativo) y `TRANSFER_IN` (positivo), con el mismo `transferId`, cartera, moneda, instante e importe absoluto, en cuentas distintas vinculadas a la cartera, sin instrumento, cantidad, precio ni comisión. Se insertan juntas en una transacción (`appendValidatedTransfer`) tras proyectar el ledger; una pata no puede existir ni revertirse sola.
- Corrección de transferencia (`PortfolioRepository.correctTransfer`, botón «Corregir» en la UI): nueva pareja inversa con `reversesTransferId` = transferencia original, cuentas e importes invertidos, fecha ≥ original; una transferencia se corrige una sola vez y una corrección no se corrige. A diferencia de las reversiones ordinarias, ambas parejas permanecen en la proyección.
- Una transferencia es neutra en el consolidado y mueve efectivo entre cuentas sin tocar unidades, coste ni exposición.
- No soportado: transferencias entre carteras, entre monedas (conversión FX) ni comisiones de transferencia (requerirán un movimiento de gasto explícito, no un importe recibido menor).

## Proyección
Código: `LedgerProjector.projectDetailed` en `core/domain/src/main/kotlin/com/aportiq/core/domain/Accounting.kt`.
- Devuelve `PortfolioProjection`: consolidado, snapshot por cuenta (`ACCOUNT`), efectivo de nivel cartera (`PORTFOLIO`) y efectivo `LEGACY_UNATTRIBUTED`.
- Efectivo por moneda y por cuenta, sin conversión implícita. El efectivo de cada cuenta y del consolidado no puede quedar negativo en ninguna moneda.
- Invariante de control por moneda: Σ efectivo de cuentas + efectivo de cartera + efectivo heredado = efectivo consolidado; si no cuadra, la proyección falla.
- Posiciones por cuenta y por listing (clave `listing:<id>`, o instrumento para histórico sin listing). Vender en una cuenta o listing solo consume su propia cantidad y coste.
- Coste medio ponderado por cuenta y listing: la comisión de compra se suma al coste; una venta retira coste proporcional a las unidades vendidas; si la posición queda a cero, el coste se anula. El consolidado agrega cantidades y costes de las cuentas (no repite las ventas contra una posición sintética).
- El coste medio es contable, no fiscal (ver Instancia y alcance).

## Valoración, P&L y FX
Código: `core/domain/src/main/kotlin/com/aportiq/core/domain/PortfolioPerformance.kt` (`PortfolioPerformanceCalculator`, `FxRateSelectionPolicy`).
- Se valora con el ledger cuyos eventos tienen fecha efectiva ≤ instante de valoración.
- Precios: por instrumento, listing y moneda exactos, base `RAW`, observados y recibidos antes del instante y con antigüedad ≤ máximo; gana la sesión más reciente y, dentro de ella, la última revisión recibida (una sola regla, `MarketPriceSelection.latestRaw`, que usan `PortfolioPerformanceCalculator` y `PortfolioMarketValuationCalculator`). Precios de otra base o revisiones de la misma sesión conviven; dos precios idénticos en instrumento, listing, moneda, ambos instantes y base son un conflicto y la valoración falla. Falta o precio obsoleto → la valoración falla.
- Convención FX: 1 unidad de `baseCurrency` = `rate` unidades de `quoteCurrency`; se usan pares directos o inversos, nunca triangulación.
- Selección FX determinista y versionada (`fx-selection-v1`): gana la observación más reciente; a igual instante, prioridad de tipo (valoración: `REFERENCE`, `MID`; transacción: `EXECUTION`, `REFERENCE`, `MID`), después prioridad de fuente, nombre de fuente, recepción más tardía y par directo.
- Toda observación FX usada debe estar observada y recibida antes del instante de conversión y tener antigüedad ≤ máximo (7 días en los snapshots diarios).
- Momento de conversión:
  - coste de compra (con comisión), ingresos netos de venta, comisiones y flujos externos: FX disponible en la fecha del evento;
  - efectivo y valor de mercado: FX disponible en el instante de valoración.
- P&L en moneda base (`PortfolioPerformanceSnapshot`): realizado (ingresos netos − coste base de lo vendido, por cuenta y listing), no realizado (valor de mercado − coste base abierto), P&L total = patrimonio − flujos externos, y contribución de efectivo/FX como residuo. Las comisiones se informan pero ya están dentro de coste e ingresos.
- La pantalla de cartera usa `PortfolioMarketValuationCalculator`: totales por divisa sin conversión, solo con precios RAW por listing; los listings sin precio fresco se listan como faltantes. `PortfolioPerformanceCalculator` alimenta los snapshots diarios ([REPORTING.md](REPORTING.md)).

## Precisión
- `BigDecimal` en todo importe, cantidad, precio y tipo de cambio; persistidos como texto en Room. Nunca `Float/Double` en contabilidad.
- Escalas explícitas: coste medio y retirada de coste en ventas, escala 16 `HALF_EVEN` (`LedgerProjector.AVERAGE_COST_SCALE`); conversión por par inverso, escala 16 `HALF_EVEN`; producto por par directo sin redondeo.
- **Redondeo a la unidad mínima de la divisa (ISO 4217, `CurrencyScale`):** el efectivo y las comisiones de un fill del paper broker se redondean HALF_EVEN a los decimales de su divisa en el punto donde se contabilizan; precios, tipos y cantidades conservan su precisión. Todavía NO se redondean los importes de los eventos del ledger introducidos a mano, los valores convertidos de las valoraciones ni el efectivo del backtest (precisión de investigación): decidir si se aplica ahí (#210).
- Fechas como epoch millis UTC; fechas de informe como fecha de calendario UTC.

## Conciliación
- No hay conciliación automática con broker ni importación de extractos. La atribución por cuenta deja preparado el saldo por cuenta y moneda para contrastarlo con un extracto (#258, #259).
- Diseño objetivo: una discrepancia queda visible y bloquea operaciones sensibles hasta resolverse con ajustes documentados.

## Límites conocidos
- Faltan eventos `DIVIDEND`, `SPLIT`, `INTEREST`, `TAX`/retención y acciones corporativas: un dividendo solo puede registrarse como `DEPOSIT`, lo que lo convierte en aportación del propietario y distorsiona TWR (#261).
- No hay evento de cambio de divisa: comprar en USD exige efectivo USD aportado como `DEPOSIT` o transferido.
- Redondeo por divisa solo en los fills del paper broker; el resto conserva la escala que resulte (#210).
- El FX de una operación se selecciona primero de forma estricta (`observedAt` y `receivedAt` ≤ instante del evento), de modo que un tipo rellenado después nunca reexpresa una operación ya valorada; solo si no hay ninguno, se admite uno con `observedAt ≤ evento` y `receivedAt ≤ instante de la valoración`; las valoraciones y decisiones mantienen la regla estricta (`receivedAt ≤ instante`). La sincronización FX rellena hacia atrás hasta la primera operación del ledger (tope 5 años). `observedAt` de BCE y Frankfurter sigue siendo las 00:00 UTC de la fecha de la tasa, no la hora de publicación (#208).
