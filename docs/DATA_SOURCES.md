# Fuentes de datos (para Claude)

Qué proveedores de mercado y FX usa AportIQ, cómo se integran, sincronizan y validan, y qué evaluación sigue abierta; modelo y persistencia en [ARCHITECTURE](ARCHITECTURE.md), uso en valoración en [REPORTING](REPORTING.md), en paper en [EXECUTION](EXECUTION.md) y en simulación en [BACKTESTING](BACKTESTING.md).

## Mapa del documento

- Decisión vigente -> proveedores elegidos y alcance
- Contratos del código -> interfaces neutrales, objetivos de sincronización y semántica de precios
- Precios EOD (EODHD) -> endpoint, timestamp de cierre, validaciones
- Cotizaciones paper (EODHD) -> bid/ask retrasado XNAS/XNYS
- Calendario y excepciones de sesión -> exchange-details y overrides oficiales
- FX de referencia -> ECB SDMX con fallback Frankfurter
- Sincronización programada -> workers, ventanas y estado
- Errores, reintentos y cuotas -> qué se reintenta y qué falla cerrado
- Calidad y procedencia -> campos conservados y controles
- Evaluación abierta de proveedores -> shortlist y PoC (#5)
- Metales -> vehículos estudiados y LBMA
- Datos en backtesting -> reglas de uso
- Límites conocidos -> bugs y huecos con issue

## Decisión vigente

- **EODHD** para cierres EOD y para cotizaciones bid/ask retrasadas del modo paper (solo XNAS/XNYS en USD). Decisión del 09/12/2026 en [DECISIONS](DECISIONS.md).
- **ECB** (SDMX EXR) como FX de referencia diario EUR, con **Frankfurter** como fallback. Solo para valoración y reporting; nunca es un tipo de ejecución: el FX de una operación real es el que aplica el broker.
- Universo cubierto hoy: listings con mapping EODHD verificado introducido por el usuario; divisas FX sincronizadas: USD y GBP frente a EUR.
- Sin SDK de proveedor: HTTP + JSON/CSV con `UrlConnectionTextHttpClient` (`core/data/src/main/kotlin/com/aportiq/core/data/UrlConnectionTextHttpClient.kt`) para poder sustituir adaptadores.
- El token EODHD viaja en la query string (lo exige la API); ninguna excepción lo arrastra: el cliente HTTP y los adaptadores EODHD sustituyen la causa original por una copia con el tipo y el mensaje redactado (`api_token=***`), sin cadena de causas (`core/data/src/main/kotlin/com/aportiq/core/data/SecretRedaction.kt`).
- Nunca se envían a un proveedor datos de cartera ni órdenes.

## Contratos del código

- `MarketPriceDataProvider` (`core/data/src/main/kotlin/com/aportiq/core/data/MarketPriceObservationSync.kt`): `sourceId` estable y `fetch(MarketPriceSyncRequest)` -> `List<MarketPriceObservation>` normalizadas con timestamps originales y procedencia.
- `MarketPriceSyncTarget` (`core/data/src/main/kotlin/com/aportiq/core/data/ListingMarketPriceSyncTargetResolver.kt`): listing, instrumento, moneda de negociación, proveedor, símbolo, exchange del proveedor, zona y calendario. Se resuelve solo desde listings activos y mappings `VERIFIED` vigentes; dos mappings verificados para el mismo listing y proveedor fallan cerrado.
- `DailyFxRateProvider` (`core/data/src/main/kotlin/com/aportiq/core/data/DailyFxRateProvider.kt`): `fetchDailyReferenceRates(currencies, startDate, endDate)`; implementado por `EcbFxProvider`, `FrankfurterFxProvider` y `FallbackFxRateProvider`.
- Repositorios neutrales: `MarketPriceObservationRepository` y `FxObservationRepository` validan y persisten sin conocer al proveedor. FX ofrece consulta por fuente y tipo, consulta transversal de candidatos de todas las fuentes y tipos (la prioridad la decide `FxRateSelectionPolicy` en dominio, versión `fx-selection-v1`) y `observationsReceivedBy` con todas las revisiones recibidas hasta un instante.
- Semántica de `MarketPriceBasis`: `RAW` (sin ajuste; valoración y reconstrucción económica), `SPLIT_ADJUSTED`, `TOTAL_RETURN_ADJUSTED` (solo análisis compatible) y `UNKNOWN` (nunca se persiste ni se promueve a una base conocida). Hoy solo se ingiere `RAW`.
- El símbolo del proveedor nunca se infiere del ticker: el mapping lo registra el usuario (`USER_CONFIRMED_EODHD_SYMBOL_AND_EXCHANGE`) y queda como procedencia.

## Precios EOD (EODHD)

- Adaptador: `core/data/src/main/kotlin/com/aportiq/core/data/EodhdMarketPriceProvider.kt` (`sourceId = "EODHD"`).
- `GET /api/eod/{SYMBOL.EXCHANGE}?from&to&period=d&fmt=json` por listing; se usan `close` como precio `RAW` en la moneda de negociación del listing y `volume` (unidades negociadas en la sesión; ausente o nulo → desconocido, negativo → respuesta inválida). `adjusted_close` y OHL se descartan. Un mismo cierre con un volumen nuevo se guarda como revisión, así que la primera sincronización tras la migración v4 completa el volumen de los últimos 30 días.
- `observedAt` = fecha de sesión a la hora de cierre del mercado en la zona del listing (no medianoche): cierre regular de `GET /api/v2/exchange-details/{EXCHANGE}`, cierre anticipado del proveedor u override oficial (buscado por el MIC del listing, la misma clave que usa el calendario paper; un override registrado con un código EODHD como `US` ya no se aplica y hay que registrarlo por MIC); los festivos `Official` y los cierres totales no generan observación.
- Validaciones: zona del listing igual a la del exchange en EODHD, fechas sin duplicar, cierre positivo, cierre no futuro respecto a la recepción (la barra del día en curso se ignora), observación dentro de la ventana pedida, lote completo validado antes de una inserción atómica.

## Cotizaciones paper (EODHD)

- Adaptador: `core/data/src/main/kotlin/com/aportiq/core/data/EodhdPaperQuoteProvider.kt`, `GET /api/us-quote-delayed?s={SYMBOL}`. Bajo demanda desde la UI; no se persiste, se guarda en caché de proceso para el simulador.
- Solo listings con MIC `XNAS`/`XNYS`, exchange EODHD `US`, USD y `America/New_York`.
- Exige símbolo, MIC y moneda coincidentes, bid y ask positivos y no cruzados, tamaños positivos, timestamps no futuros, antigüedad ≤ 20 min y eventos dentro de la sesión regular resuelta. Cualquier fallo bloquea la cotización.

## Calendario y excepciones de sesión

- `core/data/src/main/kotlin/com/aportiq/core/data/EodhdPaperSessionCalendar.kt` resuelve apertura/cierre regular, días laborables, festivos y cierres anticipados desde exchange-details (en caché por proceso). Solo XNAS/XNYS.
- `MarketSessionOverride` (cierre total, cierre anticipado, suspensión) se registra desde la UI con enlace HTTPS obligatorio al boletín del operador (y opcional al decreto) y se guarda en `aportiq-market-prices.db`. Prevalece sobre el calendario del proveedor. Criterio: [excepciones de sesión](evaluaciones/2026-12-08_eod-market-session-overrides.md).

## FX de referencia

- `core/data/src/main/kotlin/com/aportiq/core/data/EcbFxProvider.kt`: `https://data-api.ecb.europa.eu/service/data/EXR/D.{CUR+CUR}.EUR.SP00.A?format=csvdata`, `source = ECB_EXR`, `rateType = REFERENCE`, par EUR -> divisa. Obtiene la versión publicada actual, sin historial de revisiones previas a la primera descarga.
- `FrankfurterFxProvider`: `https://api.frankfurter.dev/v2/rates.csv?base=EUR&quotes=…`, `source = FRANKFURTER_BLEND`, `REFERENCE`.
- `FallbackFxRateProvider`: usa Frankfurter si ECB devuelve vacío o falla de forma transitoria; un fallo permanente de ECB se propaga. Nunca mezcla fuentes en una misma descarga.
- Sin pares sintéticos ni triangulación; máximo 25 divisas por petición; `receivedAt` se toma tras recibir la respuesta.
- `observedAt` se fija a las 00:00 UTC de la fecha publicada (ver límites).

## Sincronización programada

| Trabajo | Worker | Cadencia | Ventana |
|---|---|---|---|
| `ecb-fx-reference-sync` | `EcbFxSyncWorker` en `app/src/main/java/com/aportiq/app/EcbFxWork.kt` | 24 h, flex 6 h, red requerida | 7 días naturales UTC hasta hoy, ampliados hacia atrás hasta la primera operación del ledger (menos 7 días; tope 5 años); USD y GBP; volver a descargar una tasa sin cambios no añade filas (solo las correcciones) |
| `eodhd-market-price-sync` | `EodhdMarketPriceWorker` en `app/src/main/java/com/aportiq/app/EodhdMarketPriceWorker.kt` | 24 h, flex 6 h, red requerida | últimos 30 días |

- Programados al arrancar la app con `KEEP` y backoff exponencial; WorkManager puede aplazarlos, no son un disparador al cierre. La sincronización EOD también se lanza a mano desde la pantalla.
- Sin token EODHD, el worker termina como `NOT_CONFIGURED` sin reintentar.
- El estado EODHD (último intento, último éxito, nº de cierres, resultado, tipo de error) se guarda saneado y se muestra en la UI. Detalle: [sincronización EOD programada](evaluaciones/2026-12-08_eod-scheduled-sync-169.md).
- Replays idempotentes: mismo valor y mismo instante de mercado no se duplica; un valor distinto se guarda como revisión con su `receivedAt`.

## Errores, reintentos y cuotas

- Reintentables: errores de red, HTTP 408, 429 y 5xx. No reintentables: otros HTTP, esquema o datos inválidos, mapping ausente o ambiguo, zona inconsistente.
- EOD: hasta 3 intentos dentro de una ejecución (`MarketPriceObservationSync`) y luego `Result.retry()` de WorkManager. FX: `Result.retry()` directo.
- Un fallo permanente se registra y no se reintenta; la valoración sigue usando solo observaciones ya válidas y frescas.
- No se interpreta `Retry-After` ni se limita la tasa por plan; necesario antes de ampliar el universo con cuotas estrictas.
- Nunca registrar tokens ni respuestas completas del proveedor.

## Calidad y procedencia

- Cada precio conserva listing, instrumento, moneda, `basis`, `source`, `observedAt` y `receivedAt`; cada FX, par, tasa decimal exacta, `rateType`, `source`, `observedAt` y `receivedAt`.
- Lecturas point-in-time: nada observado o recibido después del instante valorado; antigüedad máxima de 7 días para precios y FX en snapshots.
- Valoración y snapshots leen solo la fuente `EODHD`; no hay fallback de precios entre proveedores. Cualquier fallback futuro exige mapping independiente y equivalencia validada de listing, moneda, sesión y basis, y debe quedar visible.
- Pendiente: detección de huecos, outliers y correcciones retroactivas más allá de las revisiones, y acciones corporativas del proveedor.

## Evaluación abierta de proveedores

- La PoC comparativa EODHD vs Twelve Data (#5) sigue abierta: misma muestra de 15–25 instrumentos (US, Xetra/Euronext, LSE si procede, ETC de oro/plata), validando mapping/MIC, OHLCV raw, moneda, timestamps, ≥ 5 años útiles, dividendos/splits, huecos, cuotas y derechos de uso privado y backtesting.
- Arnés: `tools/data-provider-poc/` (lee tokens del entorno, no escribe en Room, no elige ganador). CI solo ejecuta sus comprobaciones locales.
- Shortlist (05/12/2026): EODHD, Twelve Data, Alpha Vantage (contraste puntual), LSEG delayed (contraste LSE), ECB (FX). Planes, límites y fuentes: [evaluación de proveedores](evaluaciones/2026-12-05_data-providers-universe-design.md).
- No aceptar una fuente que mezcle precios CFD o indicativos con precios de bolsa sin señalarlo. No contratar plan anual antes de cerrar la PoC.
- Cobertura de índices de referencia: #78. Universo inicial: #8.

## Metales

- No confundir spot con ETC/ETP, ETF, futuros, mineras o metal físico. Primera fase: ETC/ETP cotizados de oro y plata identificados por ISIN y listing, sujetos a disponibilidad en el broker y cobertura del proveedor (#6).
- Fuera del primer universo: platino/paladio, futuros, CFD, mineras y metal físico.
- LBMA es benchmark, no instrumento; usar sus históricos exige revisar la licencia IBA. No construir series a partir de tablas web.

## Datos en backtesting

- Datasets versionados y sellados por contenido; raw y ajustado no son intercambiables ni se ajustan dos veces.
- Solo datos y acciones corporativas disponibles en el instante simulado; incluir delistings y universo point-in-time para evitar look-ahead y survivorship bias. Detalle: [BACKTESTING](BACKTESTING.md).

## Límites conocidos

- FX: `observedAt` a las 00:00 UTC en lugar de la hora de publicación, y la conversión de operaciones exige `receivedAt <= eventTime` sin backfill, de modo que una operación en divisa anterior a la primera sincronización bloquea su valoración (#208).
- Transportes FX y calendario EODHD duplicados (#242).
- Historia (contrato propuesto antes de la integración): [historia de DATA_SOURCES](evaluaciones/2026-12-09_historia-data-sources.md).
