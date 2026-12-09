package com.aportiq.core.data

import com.aportiq.core.domain.InstrumentReferenceValidator
import com.aportiq.core.domain.Listing
import com.aportiq.core.domain.ListingStatus
import com.aportiq.core.domain.ProviderInstrumentMapping
import com.aportiq.core.domain.ProviderMappingStatus

/** Fully resolved provider request identity for one exchange-specific listing. */
data class MarketPriceSyncTarget(
    val listingId: String,
    val instrumentId: String,
    val tradingCurrency: String,
    val providerId: String,
    val providerSymbol: String,
    val providerExchange: String?,
    val timezone: String = "UTC",
    val calendarId: String = "UTC",
    /** ISO 10383 market identifier: the key of market session overrides in every path (#204). */
    val mic: String
)

/**
 * Resolves sync targets exclusively from explicit listing records and verified
 * provider mappings. Ambiguous verified mappings fail closed rather than
 * silently selecting one provider symbol.
 */
object ListingMarketPriceSyncTargetResolver {
    fun resolve(
        listings: List<ListingEntity>,
        mappings: List<ProviderInstrumentMappingEntity>,
        providerId: String,
        atEpochMillis: Long
    ): List<MarketPriceSyncTarget> {
        require(providerId.isNotBlank()) { "Provider ID is required" }
        require(atEpochMillis >= 0L) { "Resolution timestamp cannot be negative" }

        val listingsById = listings.associateBy { it.id }
        require(listingsById.size == listings.size) { "Duplicate listing IDs are not allowed" }

        return listings
            .asSequence()
            .map { it.toDomainListing() }
            .filter { InstrumentReferenceValidator.isListingTradable(it, atEpochMillis) }
            .sortedBy { it.id }
            .mapNotNull { listing ->
                val eligibleMappings = mappings.asSequence()
                    .filter { it.listingId == listing.id && it.providerId == providerId }
                    .map { it.toDomainMapping() }
                    .filter {
                        InstrumentReferenceValidator.isProviderMappingUsable(
                            mapping = it,
                            listing = listing,
                            atEpochMillis = atEpochMillis
                        )
                    }
                    .toList()

                require(eligibleMappings.size <= 1) {
                    "Ambiguous verified provider mappings for listing ${listing.id} and provider $providerId"
                }

                eligibleMappings.singleOrNull()?.let { mapping ->
                    MarketPriceSyncTarget(
                        listingId = listing.id,
                        instrumentId = listing.instrumentId,
                        tradingCurrency = listing.tradingCurrency,
                        providerId = mapping.providerId,
                        providerSymbol = mapping.providerSymbol,
                        providerExchange = mapping.providerExchange,
                        timezone = listing.timezone,
                        calendarId = listing.calendarId,
                        mic = listing.mic
                    )
                }
            }
            .toList()
    }

    private fun ListingEntity.toDomainListing() = Listing(
        id = id,
        instrumentId = instrumentId,
        mic = mic,
        localSymbol = localSymbol,
        tradingCurrency = tradingCurrency,
        timezone = timezone,
        calendarId = calendarId,
        status = ListingStatus.valueOf(status),
        validFromEpochMillis = validFromEpochMillis,
        validToEpochMillis = validToEpochMillis
    )

    private fun ProviderInstrumentMappingEntity.toDomainMapping() = ProviderInstrumentMapping(
        id = id,
        providerId = providerId,
        listingId = listingId,
        providerSymbol = providerSymbol,
        providerExchange = providerExchange,
        validFromEpochMillis = validFromEpochMillis,
        validToEpochMillis = validToEpochMillis,
        verifiedAtEpochMillis = verifiedAtEpochMillis,
        verificationMethod = verificationMethod,
        status = ProviderMappingStatus.valueOf(status)
    )
}
