package com.aportiq.app

import com.aportiq.core.data.BrokerAccountMode
import com.aportiq.core.data.LedgerEventEntity
import com.aportiq.core.data.PaperTradingRepository
import com.aportiq.core.data.PortfolioRepository
import com.aportiq.core.domain.AccountAttribution
import com.aportiq.core.domain.LedgerEvent
import com.aportiq.core.domain.LedgerProjector
import com.aportiq.core.domain.LedgerType
import com.aportiq.core.domain.ApprovalMarket
import com.aportiq.core.domain.PaperBroker
import com.aportiq.core.domain.PaperBrokerAccountConfig
import com.aportiq.core.domain.PaperExecutionPolicy
import com.aportiq.core.domain.PaperMarketDataSource
import com.aportiq.core.domain.PaperPositionSeed
import com.aportiq.core.domain.PortfolioSnapshot
import java.math.BigDecimal
import kotlinx.coroutines.sync.Mutex

/**
 * Builds a paper account seed from the authoritative account-attributed ledger.
 * PaperBroker is currently single-currency and instrument-scoped, so ambiguous
 * multi-currency accounts or multiple listings of one instrument fail closed.
 */
object PaperTradingAccountSeedFactory {
    fun create(
        accountId: String,
        displayName: String,
        currency: String,
        snapshot: PortfolioSnapshot
    ): PaperBrokerAccountConfig {
        require(accountId.isNotBlank() && displayName.isNotBlank()) { "Paper account identity is required" }
        require(currency.matches(Regex("[A-Z]{3}"))) { "Paper account currency must be ISO 4217" }
        require(snapshot.cashByCurrency.keys.all { it == currency }) {
            "Paper trading currently requires a single-currency broker account"
        }
        require(snapshot.positions.values.all { it.currency == currency }) {
            "Paper account positions must use the selected trading currency"
        }
        require(snapshot.positions.values.all { !it.listingId.isNullOrBlank() }) {
            "Paper account positions must reference an explicit listing"
        }
        require(snapshot.positions.values.groupBy { it.instrumentId }.values.all { it.size == 1 }) {
            "Paper trading cannot combine multiple listings of the same instrument in one account"
        }
        return PaperBrokerAccountConfig(
            accountId = accountId,
            displayName = displayName,
            currency = currency,
            initialCash = snapshot.cashByCurrency[currency] ?: BigDecimal.ZERO,
            initialPositions = snapshot.positions.values.map { position ->
                PaperPositionSeed(
                    instrumentId = position.instrumentId,
                    quantity = position.quantity,
                    averageEntryPrice = position.averageCost
                )
            }
        )
    }
}

/**
 * Process-lifetime cache of one paper session per (portfolio, broker account).
 * Each session is reconstructed from Room after process death; a persisted
 * order without its matching broker snapshot is treated as corruption.
 */
class PaperTradingRuntime(
    private val portfolioRepository: PortfolioRepository,
    private val paperTradingRepository: PaperTradingRepository,
    private val persistence: PaperBrokerPersistence,
    private val marketDataSource: MutablePaperMarketDataSource,
    private val policy: PaperExecutionPolicy,
    private val nowEpochMillis: () -> Long = System::currentTimeMillis,
    private val supportedMarkets: Set<String> = setOf("XNAS", "XNYS")
) {
    private val sessions = mutableMapOf<Pair<String, String>, SessionEntry>()
    private val mutex = Mutex()

    suspend fun sessionFor(
        portfolioId: String,
        accountId: String,
        currency: String
    ): PaperTradingSession {
        require(portfolioId.isNotBlank() && accountId.isNotBlank()) {
            "Portfolio and broker account IDs are required"
        }
        mutex.lock()
        try {
            val key = portfolioId to accountId
            val linkedPortfolios = portfolioRepository.portfoliosForBrokerAccount(accountId)
            require(linkedPortfolios.size == 1 && linkedPortfolios.single() == portfolioId) {
                "Paper broker accounts must be linked to exactly one portfolio until snapshots are portfolio-scoped"
            }
            val account = portfolioRepository.brokerAccounts(portfolioId)
                .singleOrNull { it.id == accountId }
                ?: throw IllegalArgumentException("Broker account is not linked to the selected portfolio")
            require(account.mode == BrokerAccountMode.PAPER) {
                "Paper sessions only run on PAPER broker accounts"
            }
            val ledger = portfolioRepository.ledgerEventsWithPaper(portfolioId).map(LedgerEventEntity::toDomain)
            val projection = LedgerProjector.projectDetailed(ledger)
            val accountSnapshot = projection.accounts[accountId]
                ?: PortfolioSnapshot(emptyMap(), emptyMap())
            val accountConfig = PaperTradingAccountSeedFactory.create(
                accountId = accountId,
                displayName = account.displayName,
                currency = currency,
                snapshot = accountSnapshot
            )

            sessions[key]?.let { cached ->
                require(cached.currency == currency) {
                    "A paper session cannot change currency during its lifetime"
                }
                cached.session.recoverLedgerFromRestoredState()
                val latestLedger = portfolioRepository.ledgerEventsWithPaper(portfolioId)
                    .map(LedgerEventEntity::toDomain)
                val latestSnapshot = LedgerProjector.projectDetailed(latestLedger)
                    .accounts[accountId] ?: PortfolioSnapshot(emptyMap(), emptyMap())
                val latestConfig = PaperTradingAccountSeedFactory.create(
                    accountId = accountId,
                    displayName = account.displayName,
                    currency = currency,
                    snapshot = latestSnapshot
                )
                cached.session.verifyLedgerAccountState(latestConfig)
                return cached.session
            }

            val restored = persistence.restore(
                portfolioId = portfolioId,
                accountId = accountId,
                accountConfigurations = listOf(accountConfig),
                marketDataSource = marketDataSource,
                policy = policy,
                now = nowEpochMillis,
                supportedMarkets = supportedMarkets
            )
            if (restored == null && paperTradingRepository.ordersForPortfolio(portfolioId)
                    .any { it.brokerAccountId == accountId }
            ) {
                throw IllegalStateException(
                    "Persisted paper orders exist without a recoverable broker snapshot; execution is blocked"
                )
            }
            val broker = restored ?: PaperBroker(
                accounts = listOf(accountConfig),
                marketDataSource = marketDataSource,
                policy = policy,
                now = nowEpochMillis,
                supportedMarkets = supportedMarkets
            )
            val session = PaperTradingSession(
                portfolioId = portfolioId,
                accountId = accountId,
                broker = broker,
                repository = paperTradingRepository,
                persistence = persistence,
                nowEpochMillis = nowEpochMillis,
                listingIdForInstrument = marketDataSource::listingIdFor,
                currentMarket = { instrumentId ->
                    marketDataSource.quoteFor(instrumentId)?.let { ApprovalMarket(it.bidPrice, it.askPrice, policy) }
                }
            )
            if (restored != null) session.recoverLedgerFromRestoredState()

            // Recovery may have replayed fills into Room. Re-read the ledger
            // and require exact cash/position agreement before exposing session.
            val reconciledLedger = portfolioRepository.ledgerEventsWithPaper(portfolioId)
                .map(LedgerEventEntity::toDomain)
            val reconciledSnapshot = LedgerProjector.projectDetailed(reconciledLedger)
                .accounts[accountId] ?: PortfolioSnapshot(emptyMap(), emptyMap())
            val reconciledConfig = PaperTradingAccountSeedFactory.create(
                accountId = accountId,
                displayName = account.displayName,
                currency = currency,
                snapshot = reconciledSnapshot
            )
            session.verifyLedgerAccountState(reconciledConfig)

            sessions[key] = SessionEntry(currency, session)
            return session
        } finally {
            mutex.unlock()
        }
    }

    private data class SessionEntry(
        val currency: String,
        val session: PaperTradingSession
    )
}

private fun LedgerEventEntity.toDomain(): LedgerEvent = LedgerEvent(
    type = LedgerType.valueOf(type),
    currency = currency,
    cashAmount = BigDecimal(cashAmount),
    instrumentId = instrumentId,
    quantity = BigDecimal(quantity),
    unitPrice = BigDecimal(unitPrice),
    fee = BigDecimal(fee),
    occurredAtEpochMillis = occurredAtEpochMillis,
    id = id,
    reversesEventId = reversesEventId,
    brokerAccountId = brokerAccountId,
    accountAttribution = AccountAttribution.valueOf(accountAttribution),
    transferId = transferId,
    reversesTransferId = reversesTransferId,
    listingId = listingId
)
