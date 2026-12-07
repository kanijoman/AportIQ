package com.aportiq.core.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InstrumentListingContractTest {
    private val instrument = InstrumentReference(
        id = "instrument-1",
        name = "Example Holdings",
        instrumentType = "COMMON_STOCK"
    )

    @Test
    fun oneEconomicInstrumentCanHaveListingsInDifferentMarketsAndCurrencies() {
        val nasdaq = Listing(
            id = "listing-nasdaq",
            instrumentId = instrument.id,
            mic = "XNAS",
            localSymbol = "EXM",
            tradingCurrency = "USD",
            timezone = "America/New_York",
            calendarId = "XNYS",
            status = ListingStatus.ACTIVE
        )
        val tokyo = Listing(
            id = "listing-tokyo",
            instrumentId = instrument.id,
            mic = "XTKS",
            localSymbol = "EXM",
            tradingCurrency = "JPY",
            timezone = "Asia/Tokyo",
            calendarId = "XTKS",
            status = ListingStatus.ACTIVE
        )

        InstrumentReferenceValidator.validateInstrument(instrument)
        InstrumentReferenceValidator.validateListing(nasdaq)
        InstrumentReferenceValidator.validateListing(tokyo)

        assertTrue(nasdaq.instrumentId == tokyo.instrumentId)
        assertTrue(nasdaq.id != tokyo.id)
        assertTrue(nasdaq.tradingCurrency != tokyo.tradingCurrency)
    }

    @Test
    fun rejectsListingWithoutExplicitMarketOrValidTradingCurrency() {
        val missingMarket = listing().copy(mic = "")
        val invalidCurrency = listing().copy(tradingCurrency = "EURO")

        assertRejected { InstrumentReferenceValidator.validateListing(missingMarket) }
        assertRejected { InstrumentReferenceValidator.validateListing(invalidCurrency) }
    }

    @Test
    fun rejectsInvalidListingValidityWindow() {
        val invalid = listing().copy(
            validFromEpochMillis = 2_000L,
            validToEpochMillis = 1_000L
        )

        assertRejected { InstrumentReferenceValidator.validateListing(invalid) }
    }

    @Test
    fun listingIsTradableOnlyWhenActiveAndWithinInclusiveValidityWindow() {
        val listing = listing().copy(
            validFromEpochMillis = 1_000L,
            validToEpochMillis = 2_000L
        )

        assertTrue(InstrumentReferenceValidator.isListingTradable(listing, 1_000L))
        assertTrue(InstrumentReferenceValidator.isListingTradable(listing, 2_000L))
        assertFalse(InstrumentReferenceValidator.isListingTradable(listing, 999L))
        assertFalse(InstrumentReferenceValidator.isListingTradable(listing, 2_001L))
        assertFalse(
            InstrumentReferenceValidator.isListingTradable(
                listing.copy(status = ListingStatus.DELISTED),
                1_500L
            )
        )
    }

    @Test
    fun providerMappingMustBeVerifiedAndBoundToTheRequestedListing() {
        val mapping = verifiedMapping()

        assertTrue(InstrumentReferenceValidator.isProviderMappingUsable(mapping, listing(), 1_500L))
        assertFalse(InstrumentReferenceValidator.isProviderMappingUsable(mapping, listing().copy(id = "another-listing"), 1_500L))
        assertFalse(
            InstrumentReferenceValidator.isProviderMappingUsable(
                mapping.copy(status = ProviderMappingStatus.UNVERIFIED),
                listing(),
                1_500L
            )
        )
        assertFalse(
            InstrumentReferenceValidator.isProviderMappingUsable(
                mapping.copy(status = ProviderMappingStatus.REVOKED),
                listing(),
                1_500L
            )
        )
    }

    @Test
    fun providerMappingMustBeVerifiedAndValidAtTheRequestedInstant() {
        val mapping = verifiedMapping().copy(
            validFromEpochMillis = 1_000L,
            validToEpochMillis = 2_000L,
            verifiedAtEpochMillis = 1_200L
        )

        assertTrue(InstrumentReferenceValidator.isProviderMappingUsable(mapping, listing(), 1_500L))
        assertFalse(InstrumentReferenceValidator.isProviderMappingUsable(mapping, listing(), 1_199L))
        assertFalse(InstrumentReferenceValidator.isProviderMappingUsable(mapping, listing(), 2_001L))
        assertFalse(
            InstrumentReferenceValidator.isProviderMappingUsable(
                mapping.copy(verifiedAtEpochMillis = 1_600L),
                listing(),
                1_500L
            )
        )
    }

    @Test
    fun rejectsVerifiedProviderMappingWithoutVerificationProvenance() {
        val invalid = verifiedMapping().copy(verificationMethod = " ")

        assertRejected { InstrumentReferenceValidator.validateProviderMapping(invalid) }
    }


    @Test
    fun rejectsInstrumentWithMalformedStableIdentityOrMissingMetadata() {
        listOf(
            instrument.copy(id = "instrument with spaces"),
            instrument.copy(name = " "),
            instrument.copy(instrumentType = " "),
            instrument.copy(isin = " "),
            instrument.copy(issuer = " ")
        ).forEach { invalid ->
            assertRejected { InstrumentReferenceValidator.validateInstrument(invalid) }
        }
    }

    @Test
    fun rejectsListingWithMalformedIdentityOrMissingTradingMetadata() {
        listOf(
            listing().copy(id = "listing with spaces"),
            listing().copy(instrumentId = " "),
            listing().copy(localSymbol = " "),
            listing().copy(timezone = " "),
            listing().copy(calendarId = " "),
            listing().copy(validFromEpochMillis = -1L),
            listing().copy(validToEpochMillis = -1L)
        ).forEach { invalid ->
            assertRejected { InstrumentReferenceValidator.validateListing(invalid) }
        }
    }

    @Test
    fun rejectsProviderMappingWithMalformedIdentityOrValidityMetadata() {
        listOf(
            verifiedMapping().copy(id = " "),
            verifiedMapping().copy(providerId = " "),
            verifiedMapping().copy(listingId = " "),
            verifiedMapping().copy(providerSymbol = " "),
            verifiedMapping().copy(providerExchange = " "),
            verifiedMapping().copy(validFromEpochMillis = -1L),
            verifiedMapping().copy(validToEpochMillis = -1L),
            verifiedMapping().copy(verifiedAtEpochMillis = -1L),
            verifiedMapping().copy(validFromEpochMillis = 2_000L, validToEpochMillis = 1_000L)
        ).forEach { invalid ->
            assertRejected { InstrumentReferenceValidator.validateProviderMapping(invalid) }
        }
    }

    private fun listing() = Listing(
        id = "listing-1",
        instrumentId = instrument.id,
        mic = "XNAS",
        localSymbol = "EXM",
        tradingCurrency = "USD",
        timezone = "America/New_York",
        calendarId = "XNYS",
        status = ListingStatus.ACTIVE
    )

    private fun verifiedMapping() = ProviderInstrumentMapping(
        id = "mapping-1",
        providerId = "market-provider",
        listingId = "listing-1",
        providerSymbol = "EXM.US",
        providerExchange = "NASDAQ",
        verifiedAtEpochMillis = 1_000L,
        verificationMethod = "MANUAL_REFERENCE_CHECK",
        status = ProviderMappingStatus.VERIFIED
    )

    private fun assertRejected(block: () -> Unit) {
        try {
            block()
            throw AssertionError("Expected invalid instrument reference to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected: invalid reference metadata must fail closed.
        }
    }
}
