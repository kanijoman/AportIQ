package com.aportiq.core.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ListingMarketPriceSyncTargetResolverTest {
    @Test
    fun resolvesOnlyVerifiedCurrentMappingsForRequestedProvider() {
        val targets = ListingMarketPriceSyncTargetResolver.resolve(
            listings = listOf(listing("nasdaq", "instrument-a"), listing("xetra", "instrument-a")),
            mappings = listOf(
                mapping("nasdaq", providerId = "provider-a", symbol = "ABC.US"),
                mapping("xetra", listingId = "xetra", providerId = "provider-a", symbol = "ABC.DE", exchange = "XETR"),
                mapping("nasdaq-other-provider", listingId = "nasdaq", providerId = "provider-b", symbol = "ABC")
            ),
            providerId = "provider-a",
            atEpochMillis = 200
        )

        assertEquals(
            listOf(
                MarketPriceSyncTarget(
                    listingId = "nasdaq",
                    instrumentId = "instrument-a",
                    tradingCurrency = "USD",
                    providerId = "provider-a",
                    providerSymbol = "ABC.US",
                    providerExchange = "XNAS",
                    timezone = "UTC",
                    calendarId = "TEST",
                    mic = "XNAS"
                ),
                MarketPriceSyncTarget(
                    listingId = "xetra",
                    instrumentId = "instrument-a",
                    tradingCurrency = "EUR",
                    providerId = "provider-a",
                    providerSymbol = "ABC.DE",
                    providerExchange = "XETR",
                    timezone = "UTC",
                    calendarId = "TEST",
                    mic = "XETR"
                )
            ),
            targets
        )
    }

    @Test
    fun excludesUnverifiedRevokedAndExpiredMappings() {
        val targets = ListingMarketPriceSyncTargetResolver.resolve(
            listings = listOf(listing("nasdaq", "instrument-a")),
            mappings = listOf(
                mapping("unverified", status = "UNVERIFIED"),
                mapping("revoked", status = "REVOKED"),
                mapping("expired", validTo = 199),
                mapping("verified", symbol = "ABC.US")
            ),
            providerId = "provider-a",
            atEpochMillis = 200
        )

        assertEquals(listOf("nasdaq"), targets.map { it.listingId })
        assertEquals("ABC.US", targets.single().providerSymbol)
    }

    @Test
    fun excludesInactiveListingsAndMappingsNotYetVerifiedOrNotYetValid() {
        val targets = ListingMarketPriceSyncTargetResolver.resolve(
            listings = listOf(
                listing("inactive", "instrument-a", status = "INACTIVE"),
                listing("nasdaq", "instrument-a")
            ),
            mappings = listOf(
                mapping("inactive", listingId = "inactive"),
                mapping("future-verification", verifiedAt = 201),
                mapping("future-validity", validFrom = 201),
                mapping("verified", symbol = "ABC.US")
            ),
            providerId = "provider-a",
            atEpochMillis = 200
        )

        assertEquals(listOf("nasdaq"), targets.map { it.listingId })
    }

    @Test
    fun ignoresMappingsForUnknownListingsAndTakesInstrumentIdentityFromListing() {
        val targets = ListingMarketPriceSyncTargetResolver.resolve(
            listings = listOf(listing("nasdaq", "instrument-a")),
            mappings = listOf(
                mapping("other-listing", listingId = "missing-listing"),
                mapping("wrong-instrument", listingId = "nasdaq")
            ),
            providerId = "provider-a",
            atEpochMillis = 200
        )

        assertEquals(listOf("nasdaq"), targets.map { it.listingId })
        assertEquals("instrument-a", targets.single().instrumentId)
    }

    @Test
    fun rejectsAmbiguousVerifiedMappingsForOneListingAndProvider() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            ListingMarketPriceSyncTargetResolver.resolve(
                listings = listOf(listing("nasdaq", "instrument-a")),
                mappings = listOf(
                    mapping("first", symbol = "ABC.US"),
                    mapping("second", symbol = "ABC.N")
                ),
                providerId = "provider-a",
                atEpochMillis = 200
            )
        }
    }

    private fun listing(
        id: String,
        instrumentId: String,
        status: String = "ACTIVE",
        currency: String = if (id == "xetra") "EUR" else "USD"
    ) = ListingEntity(
        id = id,
        instrumentId = instrumentId,
        mic = if (id == "xetra") "XETR" else "XNAS",
        localSymbol = "ABC",
        tradingCurrency = currency,
        timezone = "UTC",
        calendarId = "TEST",
        status = status
    )

    private fun mapping(
        id: String,
        listingId: String = "nasdaq",
        providerId: String = "provider-a",
        symbol: String = "ABC.US",
        exchange: String? = "XNAS",
        status: String = "VERIFIED",
        validFrom: Long? = null,
        validTo: Long? = null,
        verifiedAt: Long? = 100
    ) = ProviderInstrumentMappingEntity(
        id = id,
        providerId = providerId,
        listingId = listingId,
        providerSymbol = symbol,
        providerExchange = exchange,
        validFromEpochMillis = validFrom,
        validToEpochMillis = validTo,
        verifiedAtEpochMillis = verifiedAt,
        verificationMethod = if (status == "VERIFIED") "MANUAL" else "",
        status = status
    )
}
