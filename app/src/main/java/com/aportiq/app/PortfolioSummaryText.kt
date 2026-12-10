package com.aportiq.app

import com.aportiq.core.domain.PortfolioMarketValuation
import kotlinx.coroutines.CancellationException

/** Text of the portfolio summaries shown on screen (Spanish UI copy). */
internal object PortfolioSummaryText {
    fun marketValuation(valuation: PortfolioMarketValuation): String = buildString {
        append("Valoración por divisa (RAW EODHD, máximo 7 días; sin conversión FX):\n")
        val lines = valuation.byCurrency.values.joinToString("\n") { value ->
            "${value.currency}: efectivo ${UiFormat.money(value.cash, value.currency)} + posiciones " +
                "${UiFormat.money(value.positionsMarketValue, value.currency)} = " +
                UiFormat.money(value.totalEquity, value.currency)
        }
        append(lines.ifBlank { "Sin efectivo ni precios de mercado disponibles." })
        val missing = valuation.missingPriceListingIds.joinToString(", ")
        if (missing.isNotBlank()) append("\nSin precio reciente o listing: ").append(missing)
    }

    fun periodicCollection(reportSummaries: List<String>): String =
        "Informe global · ${reportSummaries.size} carteras · periodo común UTC\n\n" +
            reportSummaries.joinToString("\n\n")
}

/** Like [runCatching], but a cancelled coroutine stays cancelled instead of becoming a captured failure. */
@Suppress("TooGenericExceptionCaught") // capturing any other failure is the point, as in runCatching
internal inline fun <T> runCatchingCancellable(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    Result.failure(failure)
}
