package com.aportiq.app

import com.aportiq.core.data.PaperTradingRepository
import com.aportiq.core.domain.PaperBroker
import com.aportiq.core.domain.PaperBrokerAccountConfig
import com.aportiq.core.domain.PaperExecutionPolicy
import com.aportiq.core.domain.PaperMarketDataSource
import com.aportiq.core.domain.PaperBrokerStateSnapshot

/**
 * Application boundary that serializes PaperBroker snapshots into Room and
 * reconstructs the simulator from the exact persisted state after process death.
 */
class PaperBrokerPersistence(
    private val repository: PaperTradingRepository
) {
    suspend fun persist(
        portfolioId: String,
        accountId: String,
        broker: PaperBroker,
        updatedAtEpochMillis: Long
    ): PaperBrokerStateSnapshot {
        require(updatedAtEpochMillis >= 0L)
        val snapshot = broker.exportState()
        require(snapshot.schemaVersion == PaperBrokerStateCodec.CURRENT_SCHEMA_VERSION) {
            "PaperBroker snapshot schema is not supported by the app codec"
        }
        require(snapshot.accounts.any { it.accountId == accountId }) {
            "Snapshot does not contain the account being persisted"
        }
        repository.saveBrokerState(
            portfolioId = portfolioId,
            accountId = accountId,
            schemaVersion = snapshot.schemaVersion,
            payload = PaperBrokerStateCodec.encode(snapshot),
            updatedAtEpochMillis = updatedAtEpochMillis
        )
        return snapshot
    }

    suspend fun restore(
        portfolioId: String,
        accountId: String,
        accountConfigurations: List<PaperBrokerAccountConfig>,
        marketDataSource: PaperMarketDataSource,
        policy: PaperExecutionPolicy,
        now: () -> Long,
        supportedMarkets: Set<String>
    ): PaperBroker? {
        val persisted = repository.restoreBrokerState(portfolioId, accountId) ?: return null
        require(persisted.schemaVersion == PaperBrokerStateCodec.CURRENT_SCHEMA_VERSION) {
            "Persisted PaperBroker schema ${persisted.schemaVersion} is not supported"
        }
        val snapshot = PaperBrokerStateCodec.decode(persisted.statePayload)
        require(snapshot.schemaVersion == persisted.schemaVersion) {
            "Persisted schema metadata does not match the snapshot payload"
        }
        require(snapshot.accounts.any { it.accountId == accountId }) {
            "Persisted snapshot does not contain the requested account"
        }
        return PaperBroker(
            accounts = accountConfigurations,
            marketDataSource = marketDataSource,
            policy = policy,
            now = now,
            supportedMarkets = supportedMarkets,
            restoredState = snapshot
        )
    }
}
