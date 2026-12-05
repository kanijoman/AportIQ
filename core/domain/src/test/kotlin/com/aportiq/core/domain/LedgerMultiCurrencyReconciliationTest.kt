package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Test

class LedgerMultiCurrencyReconciliationTest {
    private fun event(
        id: String,
        type: LedgerType,
        amount: String,
        currency: String,
        account: String? = null,
        attribution: AccountAttribution = AccountAttribution.ACCOUNT,
        transferId: String? = null,
        at: Long
    ) = LedgerEvent(
        type = type,
        currency = currency,
        cashAmount = BigDecimal(amount),
        occurredAtEpochMillis = at,
        id = id,
        brokerAccountId = account,
        accountAttribution = attribution,
        transferId = transferId
    )

    @Test fun reconcilesEachCurrencyAcrossAccountsPortfolioCashAndLegacyCash() {
        val projection = LedgerProjector.projectDetailed(listOf(
            event("eur-a", LedgerType.DEPOSIT, "100", "EUR", account = "a", at = 1),
            event("eur-b", LedgerType.DEPOSIT, "20", "EUR", account = "b", at = 2),
            event("eur-portfolio", LedgerType.DEPOSIT, "15", "EUR",
                attribution = AccountAttribution.PORTFOLIO, at = 3),
            event("usd-a", LedgerType.DEPOSIT, "200", "USD", account = "a", at = 4),
            event("usd-legacy", LedgerType.DEPOSIT, "5", "USD",
                attribution = AccountAttribution.LEGACY_UNATTRIBUTED, at = 5),
            event("transfer-out", LedgerType.TRANSFER_OUT, "-20", "EUR",
                account = "a", transferId = "internal-eur", at = 6),
            event("transfer-in", LedgerType.TRANSFER_IN, "20", "EUR",
                account = "b", transferId = "internal-eur", at = 6)
        ))

        assertEquals(0, projection.consolidated.cashByCurrency.getValue("EUR").compareTo(BigDecimal("135")))
        assertEquals(0, projection.consolidated.cashByCurrency.getValue("USD").compareTo(BigDecimal("205")))
        assertEquals(0, projection.accounts.getValue("a").cashByCurrency.getValue("EUR").compareTo(BigDecimal("80")))
        assertEquals(0, projection.accounts.getValue("b").cashByCurrency.getValue("EUR").compareTo(BigDecimal("40")))
        assertEquals(0, projection.cashByCurrencyAtPortfolioLevel.getValue("EUR").compareTo(BigDecimal("15")))
        assertEquals(0, projection.accounts.getValue("a").cashByCurrency.getValue("USD").compareTo(BigDecimal("200")))
        assertEquals(0, projection.cashByCurrencyLegacyUnattributed.getValue("USD").compareTo(BigDecimal("5")))
    }
}
