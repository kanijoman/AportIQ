package com.aportiq.core.data

import com.aportiq.core.domain.InstrumentReference
import com.aportiq.core.domain.InstrumentReferenceValidator
import com.aportiq.core.domain.VerifiedAssetClassification
import com.aportiq.core.domain.VerifiedAssetClassificationValidator
import com.aportiq.core.domain.LedgerType
import com.aportiq.core.domain.Listing
import com.aportiq.core.domain.ProviderInstrumentMapping
import java.math.BigDecimal
import java.util.UUID
import kotlinx.coroutines.flow.Flow

class PortfolioRepository(private val dao: PortfolioDao) {
    fun observePortfolios(): Flow<List<PortfolioEntity>> = dao.observePortfolios()

    suspend fun portfolio(id: String): PortfolioEntity? = dao.getPortfolio(id)

    suspend fun createPortfolio(name: String, baseCurrency: String) {
        require(name.isNotBlank()) { "Portfolio name is required" }
        require(baseCurrency.matches(Regex("[A-Z]{3}"))) { "Currency must be ISO 4217 code" }
        dao.insertPortfolio(PortfolioEntity(UUID.randomUUID().toString(), name.trim(), baseCurrency, System.currentTimeMillis()))
    }

    suspend fun getOrCreateInstrument(symbol: String, currency: String): InstrumentEntity {
        val normalized = symbol.trim().uppercase()
        require(normalized.isNotBlank()) { "Instrument symbol is required" }
        require(currency.matches(Regex("[A-Z]{3}"))) { "Invalid currency" }
        return dao.findInstrument(normalized, currency) ?: InstrumentEntity(
            id = UUID.randomUUID().toString(), symbol = normalized, name = normalized,
            currency = currency, assetType = "EQUITY"
        ).also { dao.insertInstrument(it) }
    }

    suspend fun createInstrumentWithListing(
        instrument: InstrumentReference,
        listing: Listing
    ): Pair<InstrumentEntity, ListingEntity> {
        InstrumentReferenceValidator.validateInstrument(instrument)
        InstrumentReferenceValidator.validateListing(listing)
        require(listing.instrumentId == instrument.id) {
            "Listing must belong to the created instrument"
        }
        val instrumentEntity = InstrumentEntity(
            id = instrument.id,
            symbol = listing.localSymbol.trim().uppercase(),
            name = instrument.name.trim(),
            currency = listing.tradingCurrency,
            assetType = instrument.instrumentType.trim().uppercase()
        )
        val listingEntity = listing.toEntity()
        dao.insertInstrumentWithListing(instrumentEntity, listingEntity)
        return instrumentEntity to listingEntity
    }

    suspend fun instruments(): List<InstrumentEntity> = dao.getInstruments()

    suspend fun saveAssetClassification(
        classification: VerifiedAssetClassification
    ): VerifiedAssetClassification {
        VerifiedAssetClassificationValidator.validate(classification)
        require(dao.getInstrument(classification.instrumentId) != null) {
            "Unknown instrument: ${classification.instrumentId}"
        }
        dao.insertVerifiedAssetClassification(
            AssetClassificationEntity.fromDomain(UUID.randomUUID().toString(), classification)
        )
        return classification
    }

    suspend fun assetClassificationAsOf(
        instrumentId: String,
        effectiveAtEpochMillis: Long,
        knowledgeAtEpochMillis: Long
    ): VerifiedAssetClassification? {
        require(instrumentId.isNotBlank()) { "Instrument ID is required" }
        require(effectiveAtEpochMillis >= 0L && knowledgeAtEpochMillis >= 0L) {
            "Classification as-of timestamps cannot be negative"
        }
        val eligible = dao.getAssetClassificationsForInstrument(instrumentId)
            .map { it.toDomain() }
            .filter { it.isKnownAt(knowledgeAtEpochMillis) && it.isEffectiveAt(effectiveAtEpochMillis) }
        val latestKnowledge = eligible.maxOfOrNull { it.verifiedAtEpochMillis } ?: return null
        val latest = eligible.filter { it.verifiedAtEpochMillis == latestKnowledge }
        require(latest.map { it.assetClass }.distinct().size == 1) {
            "Conflicting verified asset classifications at the requested point in time"
        }
        return latest.first()
    }

    suspend fun assetClassifications(instrumentId: String): List<VerifiedAssetClassification> {
        require(instrumentId.isNotBlank()) { "Instrument ID is required" }
        return dao.getAssetClassificationsForInstrument(instrumentId).map { it.toDomain() }
    }

    suspend fun registerListing(listing: Listing): ListingEntity {
        val entity = listing.toEntity()
        dao.registerListing(entity)
        return entity
    }

    suspend fun listingsForInstrument(instrumentId: String): List<ListingEntity> {
        require(instrumentId.isNotBlank()) { "Instrument ID is required" }
        require(dao.getInstrument(instrumentId) != null) { "Unknown instrument: $instrumentId" }
        return dao.getListingsForInstrument(instrumentId)
    }

    suspend fun registerProviderMapping(mapping: ProviderInstrumentMapping): ProviderInstrumentMappingEntity {
        val entity = mapping.toEntity()
        dao.registerProviderMapping(entity)
        return entity
    }

    suspend fun providerMappingsForListing(listingId: String): List<ProviderInstrumentMappingEntity> {
        require(listingId.isNotBlank() && dao.getListing(listingId) != null) {
            "Unknown listing: $listingId"
        }
        return dao.getProviderMappingsForListing(listingId)
    }

    suspend fun ensureManualBrokerAccount(portfolioId: String): String =
        dao.ensureManualBrokerAccount(portfolioId)

    suspend fun createManualBrokerAccount(
        portfolioId: String,
        displayName: String,
        mode: BrokerAccountMode = BrokerAccountMode.REAL
    ): BrokerAccountEntity {
        val normalizedName = displayName.trim()
        require(normalizedName.isNotBlank()) { "Account name is required" }
        require(!normalizedName.equals("Manual", ignoreCase = true)) { "Manual is a reserved account name" }
        val account = BrokerAccountEntity(
            id = UUID.randomUUID().toString(),
            provider = "MANUAL",
            displayName = normalizedName,
            mode = mode
        )
        dao.createBrokerAccountForPortfolio(portfolioId, account)
        return account
    }

    suspend fun appendEvent(event: LedgerEventEntity) {
        require(event.id.isNotBlank() && event.portfolioId.isNotBlank()) { "Event and portfolio IDs are required" }
        require(event.currency.matches(Regex("[A-Z]{3}"))) { "Invalid currency" }
        require(event.cashAmount.toBigDecimalOrNull() != null) { "Invalid cash amount" }
        require(event.quantity.toBigDecimalOrNull() != null) { "Invalid quantity" }
        require(event.unitPrice.toBigDecimalOrNull() != null) { "Invalid unit price" }
        require(event.fee.toBigDecimalOrNull() != null) { "Invalid fee" }
        val normalized = if (event.accountAttribution == "ACCOUNT" && event.brokerAccountId == null) {
            val accountId = dao.ensureManualBrokerAccount(event.portfolioId)
            event.copy(brokerAccountId = accountId)
        } else event
        dao.appendValidatedLedgerEvent(normalized)
    }

    suspend fun appendTransfer(outgoing: LedgerEventEntity, incoming: LedgerEventEntity) {
        require(outgoing.cashAmount.toBigDecimalOrNull() != null && incoming.cashAmount.toBigDecimalOrNull() != null) {
            "Invalid transfer amount"
        }
        dao.appendValidatedTransfer(outgoing, incoming)
    }

    suspend fun correctTransfer(portfolioId: String, originalTransferId: String) {
        require(portfolioId.isNotBlank() && originalTransferId.isNotBlank()) {
            "Portfolio and original transfer IDs are required"
        }
        val originalLegs = dao.getLedgerEvents(portfolioId).filter { it.transferId == originalTransferId }
        require(originalLegs.size == 2) { "Original transfer does not exist as a complete pair" }
        val originalOut = originalLegs.singleOrNull { it.type == LedgerType.TRANSFER_OUT.name }
            ?: throw IllegalArgumentException("Original transfer has no unique outgoing leg")
        val originalIn = originalLegs.singleOrNull { it.type == LedgerType.TRANSFER_IN.name }
            ?: throw IllegalArgumentException("Original transfer has no unique incoming leg")
        require(originalOut.reversesTransferId == null && originalIn.reversesTransferId == null) {
            "A transfer correction cannot correct another correction"
        }
        val correctionId = UUID.randomUUID().toString()
        val timestamp = maxOf(System.currentTimeMillis(), originalOut.occurredAtEpochMillis, originalIn.occurredAtEpochMillis)
        val outgoing = originalIn.copy(
            id = UUID.randomUUID().toString(),
            type = LedgerType.TRANSFER_OUT.name,
            cashAmount = BigDecimal(originalIn.cashAmount).negate().toPlainString(),
            occurredAtEpochMillis = timestamp,
            reversesEventId = null,
            transferId = correctionId,
            reversesTransferId = originalTransferId
        )
        val incoming = originalOut.copy(
            id = UUID.randomUUID().toString(),
            type = LedgerType.TRANSFER_IN.name,
            cashAmount = BigDecimal(originalOut.cashAmount).negate().toPlainString(),
            occurredAtEpochMillis = timestamp,
            reversesEventId = null,
            transferId = correctionId,
            reversesTransferId = originalTransferId
        )
        dao.appendValidatedTransferCorrection(originalTransferId, outgoing, incoming)
    }

    /** The real ledger: events of PAPER accounts are left out, so valuations and reports never see simulated trades. */
    suspend fun ledgerEvents(portfolioId: String): List<LedgerEventEntity> = dao.getRealLedgerEvents(portfolioId)

    /** Real and paper events together; only the paper session reconstruction needs them. */
    suspend fun ledgerEventsWithPaper(portfolioId: String): List<LedgerEventEntity> = dao.getLedgerEvents(portfolioId)

    suspend fun brokerAccounts(portfolioId: String): List<BrokerAccountEntity> =
        dao.getBrokerAccountsForPortfolio(portfolioId)

    suspend fun portfoliosForBrokerAccount(accountId: String): List<String> =
        dao.getPortfolioIdsForBrokerAccount(accountId)

    suspend fun ledgerEventsForAccount(portfolioId: String, accountId: String): List<LedgerEventEntity> {
        require(portfolioId.isNotBlank() && accountId.isNotBlank()) { "Portfolio and account IDs are required" }
        require(dao.isBrokerAccountLinked(portfolioId, accountId)) {
            "Broker account $accountId is not linked to portfolio $portfolioId"
        }
        return dao.getLedgerEventsForAccount(portfolioId, accountId)
    }
}
