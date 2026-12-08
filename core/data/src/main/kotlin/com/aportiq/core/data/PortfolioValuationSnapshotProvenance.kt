package com.aportiq.core.data

import java.security.MessageDigest

/**
 * Recomputable point-in-time fingerprint. Events entered after the valuation
 * instant are excluded; if a later backdated ledger event changes the as-of
 * ledger, the stored snapshot is no longer considered verifiable.
 */
object PortfolioValuationSnapshotProvenance {
    fun digest(
        portfolioId: String,
        valuationAtEpochMillis: Long,
        ledgerEvents: List<LedgerEventEntity>,
        performancePayload: String
    ): String {
        require(portfolioId.isNotBlank())
        require(valuationAtEpochMillis >= 0L)
        val ledger = ledgerEvents
            .filter { it.occurredAtEpochMillis <= valuationAtEpochMillis }
            .sortedWith(compareBy<LedgerEventEntity> { it.occurredAtEpochMillis }.thenBy { it.id })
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
        val source = "$portfolioId\n$valuationAtEpochMillis\n$ledger\n$performancePayload"
        return MessageDigest.getInstance("SHA-256")
            .digest(source.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
    }
}
