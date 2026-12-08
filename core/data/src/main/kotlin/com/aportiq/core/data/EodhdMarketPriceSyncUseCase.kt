package com.aportiq.core.data

/**
 * Resolves only active listings with a currently valid, verified mapping for
 * the configured provider, then delegates fetching, validation and atomic
 * append-only persistence to the provider-neutral sync pipeline.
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
    ): MarketPriceSyncResult {
        require(fromEpochMillis >= 0L) { "Start timestamp cannot be negative" }
        require(toEpochMillis >= fromEpochMillis) {
            "End timestamp cannot precede start timestamp"
        }
        val resolvedAt = nowEpochMillis()
        require(resolvedAt >= 0L) { "Current timestamp cannot be negative" }

        val listings = portfolioRepository.instruments()
            .flatMap { instrument -> portfolioRepository.listingsForInstrument(instrument.id) }
        val mappings = listings.flatMap { listing ->
            portfolioRepository.providerMappingsForListing(listing.id)
        }
        val targets = ListingMarketPriceSyncTargetResolver.resolve(
            listings = listings,
            mappings = mappings,
            providerId = provider.sourceId,
            atEpochMillis = resolvedAt
        )
        require(targets.isNotEmpty()) {
            "No active listing has a verified current mapping for provider ${provider.sourceId}"
        }

        return MarketPriceObservationSync(
            provider = provider,
            repository = marketPriceRepository,
            nowEpochMillis = nowEpochMillis
        ).sync(
            targets = targets.toSet(),
            fromEpochMillis = fromEpochMillis,
            toEpochMillis = toEpochMillis
        )
    }
}
