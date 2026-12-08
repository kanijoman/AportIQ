package com.aportiq.core.data

import com.aportiq.core.domain.MarketPriceObservation

/**
 * EODHD adapter scaffold. The provider contract is intentionally provider-neutral;
 * parsing and transport behavior are introduced behind the tests in the next commit.
 */
class EodhdMarketPriceProvider(
    private val apiToken: String,
    private val httpGet: suspend (String) -> String = { url ->
        UrlConnectionTextHttpClient(
            connectTimeoutMillis = 10_000,
            readTimeoutMillis = 20_000,
            userAgent = "AportIQ/0.1"
        ).get(url)
    },
    private val nowEpochMillis: () -> Long = System::currentTimeMillis
) : MarketPriceDataProvider {
    override val sourceId: String = "EODHD"

    override suspend fun fetch(request: MarketPriceSyncRequest): List<MarketPriceObservation> =
        emptyList()
}
