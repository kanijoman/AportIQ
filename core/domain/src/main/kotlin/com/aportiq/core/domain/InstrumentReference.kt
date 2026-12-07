package com.aportiq.core.domain

private val instrumentIdPattern = Regex("[A-Za-z0-9._:-]+")
private val micPattern = Regex("[A-Z0-9]{4}")
private val currencyPattern = Regex("[A-Z]{3}")

/** Stable economic identity. Tickers and trading currencies belong to Listing, not InstrumentReference. */
data class InstrumentReference(
    val id: String,
    val name: String,
    val instrumentType: String,
    val isin: String? = null,
    val issuer: String? = null
)

enum class ListingStatus {
    ACTIVE,
    INACTIVE,
    DELISTED
}

/** A venue-specific tradable representation of one economic instrument. */
data class Listing(
    val id: String,
    val instrumentId: String,
    val mic: String,
    val localSymbol: String,
    val tradingCurrency: String,
    val timezone: String,
    val calendarId: String,
    val status: ListingStatus,
    val validFromEpochMillis: Long? = null,
    val validToEpochMillis: Long? = null
)

enum class ProviderMappingStatus {
    UNVERIFIED,
    VERIFIED,
    REVOKED
}

/** Explicit, auditable provider identifier mapping for one Listing. */
data class ProviderInstrumentMapping(
    val id: String,
    val providerId: String,
    val listingId: String,
    val providerSymbol: String,
    val providerExchange: String? = null,
    val validFromEpochMillis: Long? = null,
    val validToEpochMillis: Long? = null,
    val verifiedAtEpochMillis: Long? = null,
    val verificationMethod: String = "",
    val status: ProviderMappingStatus
)

object InstrumentReferenceValidator {
    fun validateInstrument(instrument: InstrumentReference) {
        require(instrument.id.isNotBlank() && instrumentIdPattern.matches(instrument.id)) {
            "Instrument ID is required and must be a stable identifier"
        }
        require(instrument.name.isNotBlank()) { "Instrument name is required" }
        require(instrument.instrumentType.isNotBlank()) { "Instrument type is required" }
        require(instrument.isin == null || instrument.isin.isNotBlank()) { "ISIN cannot be blank" }
        require(instrument.issuer == null || instrument.issuer.isNotBlank()) { "Issuer cannot be blank" }
    }

    fun validateListing(listing: Listing) {
        require(listing.id.isNotBlank() && instrumentIdPattern.matches(listing.id)) {
            "Listing ID is required and must be a stable identifier"
        }
        require(listing.instrumentId.isNotBlank() && instrumentIdPattern.matches(listing.instrumentId)) {
            "Listing must reference an instrument"
        }
        require(micPattern.matches(listing.mic)) { "Listing MIC must be a four-character market identifier" }
        require(listing.localSymbol.isNotBlank()) { "Listing local symbol is required" }
        require(currencyPattern.matches(listing.tradingCurrency)) { "Invalid listing trading currency" }
        require(listing.timezone.isNotBlank()) { "Listing timezone is required" }
        require(listing.calendarId.isNotBlank()) { "Listing calendar is required" }
        validateValidityWindow(listing.validFromEpochMillis, listing.validToEpochMillis)
    }

    fun validateProviderMapping(mapping: ProviderInstrumentMapping) {
        require(mapping.id.isNotBlank()) { "Provider mapping ID is required" }
        require(mapping.providerId.isNotBlank()) { "Provider ID is required" }
        require(mapping.listingId.isNotBlank()) { "Provider mapping must reference a listing" }
        require(mapping.providerSymbol.isNotBlank()) { "Provider symbol is required" }
        require(mapping.providerExchange == null || mapping.providerExchange.isNotBlank()) {
            "Provider exchange cannot be blank"
        }
        validateValidityWindow(mapping.validFromEpochMillis, mapping.validToEpochMillis)
        if (mapping.status == ProviderMappingStatus.VERIFIED) {
            require(mapping.verifiedAtEpochMillis != null && mapping.verifiedAtEpochMillis >= 0L) {
                "Verified provider mapping requires a valid verification timestamp"
            }
            require(mapping.verificationMethod.isNotBlank()) {
                "Verified provider mapping requires verification provenance"
            }
        }
    }

    fun isListingTradable(listing: Listing, atEpochMillis: Long): Boolean {
        if (atEpochMillis < 0L) return false
        return runCatching { validateListing(listing) }.isSuccess &&
            listing.status == ListingStatus.ACTIVE &&
            isWithinWindow(listing.validFromEpochMillis, listing.validToEpochMillis, atEpochMillis)
    }

    fun isProviderMappingUsable(
        mapping: ProviderInstrumentMapping,
        listing: Listing,
        atEpochMillis: Long
    ): Boolean {
        if (atEpochMillis < 0L || listing.id.isBlank()) return false
        if (!isListingTradable(listing, atEpochMillis)) return false
        if (runCatching { validateProviderMapping(mapping) }.isFailure) return false
        val verifiedAt = mapping.verifiedAtEpochMillis ?: return false
        return mapping.status == ProviderMappingStatus.VERIFIED &&
            mapping.listingId == listing.id &&
            verifiedAt <= atEpochMillis &&
            isWithinWindow(mapping.validFromEpochMillis, mapping.validToEpochMillis, atEpochMillis)
    }

    private fun validateValidityWindow(from: Long?, to: Long?) {
        require(from == null || from >= 0L) { "Validity start cannot be negative" }
        require(to == null || to >= 0L) { "Validity end cannot be negative" }
        require(from == null || to == null || from <= to) { "Validity start must not follow validity end" }
    }

    private fun isWithinWindow(from: Long?, to: Long?, at: Long): Boolean =
        (from == null || at >= from) && (to == null || at <= to)
}
