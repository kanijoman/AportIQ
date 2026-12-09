# Historia de DATA_SOURCES.md (archivo)

Historia archivada: contenido de `docs/DATA_SOURCES.md` y `docs/PROVIDER_INTEGRATION_CONTRACTS.md` (05/12/2026) que describía un contrato propuesto antes de integrar proveedores; el estado vigente está en [DATA_SOURCES.md](../DATA_SOURCES.md). `PROVIDER_INTEGRATION_CONTRACTS.md` se fusionó en DATA_SOURCES y se eliminó.

## Contrato lógico propuesto (no implementado así)

Puertos propuestos entonces:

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

También proponía tipos `MarketBar` (OHLCV con `qualityFlags` y `sourceRevision`), `ProviderFetchResult` (con `rawPayloadHash` y categoría de error) y `CorporateAction`, y una taxonomía de errores `AUTHENTICATION`, `RATE_LIMIT`, `NOT_ENTITLED`, `NOT_FOUND`, `INVALID_MAPPING`, `TRANSIENT_NETWORK`, `PROVIDER_SCHEMA_CHANGED`, `EMPTY_DATA`.

Lo implementado es más estrecho: `MarketPriceDataProvider.fetch(MarketPriceSyncRequest)` devuelve cierres `RAW` normalizados, los errores son `MarketPriceProviderException` con `retryable`, no hay búsqueda de listings en el proveedor (el mapping lo introduce el usuario) ni acciones corporativas del proveedor.

## Afirmaciones superadas

- "No cambiar Room ni el ledger hasta validar modelo y proveedor": Room incorporó listings, mappings, precios y FX antes de cerrar la PoC (#5).
- "La política de fallback y la planificación periódica de sincronización siguen pendientes": ya existen el fallback Frankfurter y los workers periódicos de FX y precios.
- EODHD y Twelve Data figuraban como candidatos en igualdad; el 09/12/2026 se eligió EODHD, con la PoC comparativa aún abierta.
