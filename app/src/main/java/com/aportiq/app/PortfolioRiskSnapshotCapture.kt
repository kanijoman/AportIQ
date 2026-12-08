package com.aportiq.app

import com.aportiq.core.data.FxObservationRepository
import com.aportiq.core.data.LedgerEventEntity
import com.aportiq.core.data.MarketPriceObservationRepository
import com.aportiq.core.data.PortfolioDao
import com.aportiq.core.data.PortfolioValuationSnapshotDao
import com.aportiq.core.data.PortfolioValuationSnapshotEntity
import com.aportiq.core.data.PortfolioPerformanceSnapshotCodec
import com.aportiq.core.domain.AccountAttribution
import com.aportiq.core.domain.FxRateSelectionPolicy
import com.aportiq.core.domain.LedgerEvent
import com.aportiq.core.domain.LedgerType
import com.aportiq.core.domain.PortfolioPerformanceCalculator
import com.aportiq.core.domain.PortfolioValuationSnapshotValidator
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.CancellationException

data class SnapshotCaptureResult(
    val captured: Int,
    val alreadyCaptured: Int,
    val incomplete: Int
)

/**
 * Captures a UTC calendar-day snapshot only from the actual ledger and the
 * RAW/FX observations that were already received at the valuation instant.
 * Weekend and exchange-holiday dates are captured too, using the latest
 * eligible close within the seven-day freshness window; missing/stale inputs
 * cause a skip, never a partial snapshot or a later-data backfill.
 */
class PortfolioRiskSnapshotCapture(
    private val portfolios: PortfolioDao,
    private val snapshots: PortfolioValuationSnapshotDao,
    private val marketPrices: MarketPriceObservationRepository,
    private val fxObservations: FxObservationRepository,
    private val now: () -> Long = System::currentTimeMillis
) {
    companion object {
        const val MAX_DATA_AGE_MILLIS = 7L * 24L * 60L * 60L * 1000L
    }

    suspend fun captureAll(): SnapshotCaptureResult {
        val valuationAt = now()
        require(valuationAt >= 0L) { "Snapshot valuation time is invalid" }
        val dateUtc = Instant.ofEpochMilli(valuationAt).atZone(ZoneOffset.UTC).toLocalDate().toString()
        var captured = 0
        var alreadyCaptured = 0
        var incomplete = 0

        val market = marketPrices.observationsAsOf("EODHD", valuationAt, MAX_DATA_AGE_MILLIS)
        // Include locally retained historical FX so past trades/flows can be translated
        // at their own timestamps; the calculator still enforces the freshness window
        // independently at each transaction and at the current valuation instant.
        val fx = fxObservations.observationsAsOf(valuationAt, valuationAt)

        portfolios.getAllPortfolios().forEach { portfolio ->
            if (snapshots.getForDate(portfolio.id, dateUtc) != null) {
                alreadyCaptured++
                return@forEach
            }
            try {
                val ledgerRows = portfolios.getLedgerEvents(portfolio.id)
                val events = ledgerRows.map(LedgerEventEntity::toDomain)
                val performance = PortfolioPerformanceCalculator.calculate(
                    events = events,
                    marketPrices = market,
                    fxObservations = fx,
                    baseCurrency = portfolio.baseCurrency,
                    valuationAtEpochMillis = valuationAt,
                    maxDataAgeMillis = MAX_DATA_AGE_MILLIS,
                    fxSelectionPolicy = FxRateSelectionPolicy.DEFAULT
                )
                val payload = PortfolioPerformanceSnapshotCodec.encode(performance)
                val digest = provenanceDigest(portfolio.id, ledgerRows, payload)
                val metadata = com.aportiq.core.domain.PortfolioValuationSnapshot(
                    portfolioId = portfolio.id,
                    valuationDateUtc = dateUtc,
                    valuationAtEpochMillis = valuationAt,
                    capturedAtEpochMillis = now().coerceAtLeast(valuationAt),
                    baseCurrency = portfolio.baseCurrency,
                    totalEquityBase = performance.totalEquityBase,
                    marketValueBase = performance.marketValueBase,
                    cashValueBase = performance.cashValueBase,
                    externalFlowsBase = performance.externalFlowsBase,
                    fxSelectionPolicyVersion = performance.fxSelectionPolicyVersion,
                    provenanceDigest = digest,
                    maxDataAgeMillis = MAX_DATA_AGE_MILLIS
                )
                PortfolioValuationSnapshotValidator.validate(metadata)
                val entity = PortfolioValuationSnapshotEntity(
                    id = UUID.randomUUID().toString(),
                    portfolioId = metadata.portfolioId,
                    valuationDateUtc = metadata.valuationDateUtc,
                    valuationAtEpochMillis = metadata.valuationAtEpochMillis,
                    capturedAtEpochMillis = metadata.capturedAtEpochMillis,
                    baseCurrency = metadata.baseCurrency,
                    totalEquityBase = metadata.totalEquityBase.toPlainString(),
                    marketValueBase = metadata.marketValueBase.toPlainString(),
                    cashValueBase = metadata.cashValueBase.toPlainString(),
                    externalFlowsBase = metadata.externalFlowsBase.toPlainString(),
                    fxSelectionPolicyVersion = metadata.fxSelectionPolicyVersion,
                    provenanceDigest = metadata.provenanceDigest,
                    maxDataAgeMillis = metadata.maxDataAgeMillis,
                    performancePayload = payload
                )
                snapshots.saveCompleteSnapshot(entity)
                captured++
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Incomplete or stale input sets are deliberately not persisted.
                incomplete++
            }
        }
        return SnapshotCaptureResult(captured, alreadyCaptured, incomplete)
    }

    private fun provenanceDigest(
        portfolioId: String,
        events: List<LedgerEventEntity>,
        performancePayload: String
    ): String {
        val ledger = events.sortedWith(compareBy<LedgerEventEntity> { it.occurredAtEpochMillis }.thenBy { it.id })
            .joinToString("\n") { event ->
                listOf(
                    event.id, event.type, event.currency, event.quantity, event.unitPrice,
                    event.fee, event.cashAmount, event.occurredAtEpochMillis.toString(),
                    event.instrumentId.orEmpty(), event.listingId.orEmpty(),
                    event.brokerAccountId.orEmpty(), event.accountAttribution,
                    event.reversesEventId.orEmpty(), event.transferId.orEmpty(),
                    event.reversesTransferId.orEmpty()
                ).joinToString("|")
            }
        val source = "$portfolioId\n$ledger\n$performancePayload"
        return MessageDigest.getInstance("SHA-256")
            .digest(source.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
    }
}

private fun LedgerEventEntity.toDomain() = LedgerEvent(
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
