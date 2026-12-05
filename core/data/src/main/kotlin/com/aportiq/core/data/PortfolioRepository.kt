package com.aportiq.core.data

import java.util.UUID
import kotlinx.coroutines.flow.Flow

class PortfolioRepository(private val dao: PortfolioDao) {
    fun observePortfolios(): Flow<List<PortfolioEntity>> = dao.observePortfolios()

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

    suspend fun ensureManualBrokerAccount(portfolioId: String): String =
        dao.ensureManualBrokerAccount(portfolioId)

    suspend fun createManualBrokerAccount(portfolioId: String, displayName: String): BrokerAccountEntity {
        val normalizedName = displayName.trim()
        require(normalizedName.isNotBlank()) { "Account name is required" }
        require(!normalizedName.equals("Manual", ignoreCase = true)) { "Manual is a reserved account name" }
        val account = BrokerAccountEntity(
            id = UUID.randomUUID().toString(),
            provider = "MANUAL",
            displayName = normalizedName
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

    suspend fun ledgerEvents(portfolioId: String): List<LedgerEventEntity> = dao.getLedgerEvents(portfolioId)

    suspend fun brokerAccounts(portfolioId: String): List<BrokerAccountEntity> =
        dao.getBrokerAccountsForPortfolio(portfolioId)

    suspend fun ledgerEventsForAccount(portfolioId: String, accountId: String): List<LedgerEventEntity> {
        require(portfolioId.isNotBlank() && accountId.isNotBlank()) { "Portfolio and account IDs are required" }
        require(dao.isBrokerAccountLinked(portfolioId, accountId)) {
            "Broker account $accountId is not linked to portfolio $portfolioId"
        }
        return dao.getLedgerEventsForAccount(portfolioId, accountId)
    }
}
