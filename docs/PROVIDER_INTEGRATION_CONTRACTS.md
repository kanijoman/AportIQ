# Contratos de integración de proveedores de mercado

**Estado:** contrato lógico propuesto; no implica selección de proveedor ni persistencia física.
**Fecha:** 2026-12-05

## Objetivo

La app consume un modelo canónico. Los adaptadores traducen APIs externas a ese modelo; ni estrategias ni contabilidad conocen símbolos, nombres de campos, códigos de error o planes comerciales de un proveedor. La PoC de tools/data-provider-poc verifica cobertura y forma de datos, no ejecuta órdenes ni escribe en Room.

## Contratos de dominio

| Tipo | Campos esenciales | Invariantes |
|---|---|---|
| Instrument | instrumentId, assetClass, instrumentType, isin?, name, issuer?, underlying? | Identidad económica estable; nunca usar ticker como ID. |
| Listing | listingId, instrumentId, mic, localSymbol, tradingCurrency, timezone, calendarId, validFrom?, validTo? | Un instrumento puede tener varios listings. MIC y moneda no se infieren del ticker. |
| ProviderInstrumentMapping | providerId, listingId, providerSymbol, providerExchange?, vigencia, verifiedAt, verificationMethod, mappingStatus | Mapping explícito, auditable y revocable; búsqueda aproximada no lo valida. |
| MarketBar | listingId, providerId, eventDate, receivedAt, interval, OHLCV, currency, priceBasis, session?, qualityFlags, sourceRevision? | Decimales exactos; moneda y base obligatorias; preservar procedencia y tiempos. |
| ProviderFetchResult | providerId, requestedMapping, resolvedInstrument, bars, requestStartedAt, receivedAt, providerStatus, errorCategory?, rawPayloadHash? | Error y respuesta vacía son estados distintos. |
| CorporateAction | instrumentId, providerId, kind, exDate, effectiveDate?, ratio?, cashAmount?, currency?, receivedAt | Evento separado de barras; no aplicar ajustes dos veces. |
| FxRate | baseCurrency, quoteCurrency, rate, rateType, eventTime, receivedAt, providerId | Distinguir referencia, mid/bid/ask y ejecución. |

### Semántica de precios

- RAW: precio sin ajuste; base para observación de mercado y reconstrucción económica.
- SPLIT_ADJUSTED: ajustado por splits; documentar tratamiento de volumen.
- TOTAL_RETURN_ADJUSTED: incorpora dividendos/distribuciones según metodología; solo para análisis compatible.
- UNKNOWN: nunca promover silenciosamente a una base conocida.

EODHD devuelve OHLC y adjusted_close; no etiquetar adjusted_close como OHLC total-return sin validar metodología. Twelve Data expone adjust=none|splits|dividends|all. La PoC solicita explícitamente datos raw en ambos.

## Interfaces de puerto

```kotlin
interface MarketDataProvider {
    val providerId: ProviderId
    suspend fun fetchDailyBars(
        mapping: ProviderInstrumentMapping,
        range: DateRange,
        priceBasis: PriceBasis = PriceBasis.RAW
    ): ProviderFetchResult
}

interface InstrumentReferenceProvider {
    val providerId: ProviderId
    suspend fun searchListings(query: InstrumentQuery): List<UnverifiedListingCandidate>
    suspend fun getExchangeCatalog(): List<ProviderExchange>
}
```

La búsqueda devuelve candidatos no verificados. Solo un proceso explícito puede crear un ProviderInstrumentMapping activo. La interfaz de referencia es opcional: un proveedor puede implementar precios sin ofrecer catálogo completo.

### Contrato y persistencia de FX

Las tasas FX se normalizan como `FxObservation`: `baseCurrency`, `quoteCurrency`, `rate`, `rateType`, `observedAtEpochMillis`, `receivedAtEpochMillis` y `source` (ID estable del proveedor). La convención es una unidad de moneda base expresada en unidades de moneda cotizada. `REFERENCE`, `MID`, `BID`, `ASK` y `EXECUTION` son tipos distintos y no se deben mezclar en una misma valoración sin una política explícita.

`FxObservationRepository` persiste las observaciones sin conocer el proveedor. Ofrece una consulta específica por proveedor/tipo y una consulta transversal por instante (`observationsAsOf(asOfEpochMillis, maxAgeMillis)`) que devuelve candidatos de todos los proveedores y tipos elegibles para que la política de dominio decida. Ambas consultas exigen que `observedAt` y `receivedAt` sean anteriores o iguales al instante solicitado y aplican el límite de frescura. La consulta transversal expone solo la última revisión recibida hasta ese instante para cada combinación de par, proveedor, tipo de tasa y timestamp de mercado; no oculta candidatos de otras fuentes ni tipos. Esto evita look-ahead sin delegar prioridades de negocio a Room.

`EcbFxProvider` implementa el primer adaptador de referencia: consulta `https://data-api.ecb.europa.eu/service/data/EXR/` con la serie diaria `D.<CURRENCY>.EUR.SP00.A`, formato CSV. Normaliza la tasa como EUR → divisa cotizada, `source=ECB_EXR` y `rateType=REFERENCE`; no crea pares sintéticos ni infiere divisas no devueltas por el ECB. La consulta no solicita el flujo histórico de revisiones/eliminaciones: obtiene la versión actualmente publicada. `receivedAtEpochMillis` refleja la descarga real. Las sucesivas descargas preservan las revisiones observadas localmente, pero no permiten reconstruir revisiones anteriores a la primera descarga. `EcbFxSync` guarda los resultados mediante `FxObservationRepository`. La llamada de red es bloqueante y debe ejecutarse en un worker fuera del hilo principal. La app programa `EcbFxSyncWorker` con WorkManager al iniciar: trabajo periódico único de 24 horas, flex de 6 horas y constraint `CONNECTED`; la política `KEEP` evita duplicar la planificación. El worker consulta USD y GBP en una ventana móvil de siete días UTC. WorkManager puede aplazar la ejecución y no debe interpretarse como reloj exacto de cierre de mercado. Los errores de transporte de red y HTTP 408/429/5xx se marcan reintentables; errores de respuesta/schema no. La fuente oficial describe el servicio SDMX, los filtros por periodo, los formatos CSV/JSON y el parámetro `includeHistory`: https://data.ecb.europa.eu/help/getting-data-web-services-sdmx-0 y https://data.ecb.europa.eu/help/api/data-examples.


## Errores, cuotas y resiliencia

- Errores tipados: AUTHENTICATION, RATE_LIMIT, NOT_ENTITLED, NOT_FOUND, INVALID_MAPPING, TRANSIENT_NETWORK, PROVIDER_SCHEMA_CHANGED y EMPTY_DATA.
- Reintentar fallos de red y HTTP 408/429/5xx con backoff exponencial de WorkManager. No reintentar respuestas HTTP no transitorias ni errores de esquema/datos. La integración ECB inicial no interpreta `Retry-After`; debe añadirse antes de adoptar proveedores con cuotas más estrictas.
- Limitar concurrencia y solicitudes por ventana; la cuota se configura por plan, no se codifica en estrategias.
- Registrar request ID si existe, latencia, rango, número de barras y recepción. Nunca registrar API keys.
- Fallback solo con mapping independiente y equivalencia validada de listing, moneda, sesión y price basis. La fuente alternativa siempre queda visible.
- Idempotencia: clave de deduplicación con proveedor, mapping, intervalo, fecha/sesión y price basis.
- No enviar datos de cartera ni órdenes a proveedores de mercado.

## Decisión de integración

La primera implementación debe ser un módulo de dominio neutral y adaptadores separados. No incorporar un SDK oficial como dependencia obligatoria: la PoC usa HTTP/JSON para facilitar sustitución. No cambiar Room ni el ledger hasta validar modelo y proveedor y crear una issue específica.

## Fuentes de contrato (2026-12-05)

- EODHD OpenAPI: https://eodhistoricaldata.github.io/EODHD-openapi/redoc.html
- EODHD exchange/reference APIs: https://eodhd.com/financial-apis/exchanges-api-list-of-tickers-and-trading-hours
- Twelve Data Time Series: https://twelvedata.com/docs/market-data/time-series
- Twelve Data API: https://twelvedata.com/docs/

Los campos y límites comerciales pueden cambiar; verificar plan, permisos, cobertura y licencia antes de ejecutar la PoC con datos reales.