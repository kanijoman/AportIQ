package com.aportiq.core.data

/**
 * Coordinates verified listing resolution, EODHD fetching and append-only
 * market-price persistence. The behavior is implemented in the GREEN phase.
 */
class EodhdMarketPriceSyncUseCase(
    private val portfolioRepository: PortfolioRepository,
    private val marketPriceRepository: MarketPriceObservationRepository,
    private val provider: MarketPriceDataProvider,
    private val nowEpochMillis: () -> Long
) {
    suspend fun sync(
        fromEpochMillis: Long,
        toEpochMillis: Long
    ): MarketPriceSyncResult =
        throw UnsupportedOperationException("EODHD market-price sync is not implemented yet")
}
