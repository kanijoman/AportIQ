package com.aportiq.app

import com.aportiq.core.domain.PaperMarketQuote
import com.aportiq.core.domain.PaperExecutionPolicy
import com.aportiq.core.data.PaperQuoteTarget
import org.json.JSONObject

/**
 * Canonical, versioned approval payload for the exact quote shown to the user.
 * Decimal values are strings to preserve BigDecimal precision and scale.
 */
object PaperQuoteApprovalCodec {
    const val SCHEMA_VERSION = 1

    fun matchesPolicy(payload: String?, policy: PaperExecutionPolicy): Boolean {
        if (payload.isNullOrBlank()) return false
        return runCatching {
            val value = JSONObject(payload)
            value.getInt("schemaVersion") == SCHEMA_VERSION &&
                value.getLong("maxQuoteAgeMillis") == policy.maxQuoteAgeMillis &&
                value.getString("slippageBps") == policy.slippageBps.toPlainString() &&
                value.getString("fixedFee") == policy.fixedFee.toPlainString() &&
                value.getString("proportionalFeeRate") == policy.proportionalFeeRate.toPlainString()
        }.getOrDefault(false)
    }

    fun matchesListingMapping(payload: String?, target: PaperQuoteTarget): Boolean {
        if (payload.isNullOrBlank()) return false
        return runCatching {
            val value = JSONObject(payload)
            value.getInt("schemaVersion") == SCHEMA_VERSION &&
                value.getString("listingId") == target.listingId &&
                value.getString("instrumentId") == target.instrumentId &&
                value.getString("marketId") == target.mic &&
                value.getString("providerSymbol") == target.providerSymbol &&
                value.getString("providerExchange") == target.providerExchange &&
                value.getString("timezone") == target.timezone &&
                value.getString("currency") == target.tradingCurrency
        }.getOrDefault(false)
    }

    fun encode(target: PaperQuoteTarget, quote: PaperMarketQuote, policy: PaperExecutionPolicy) : String {
        require(target.listingId.isNotBlank()) { "Quote approval requires a listing ID" }
        require(target.providerSymbol.isNotBlank() && target.providerExchange == "US" &&
            target.mic in setOf("XNAS", "XNYS") && target.tradingCurrency == "USD" &&
            target.timezone == "America/New_York"
        ) { "Quote approval requires a supported US listing mapping" }
        require(quote.instrumentId == target.instrumentId && quote.marketId == target.mic &&
            quote.currency == target.tradingCurrency
        ) { "Quote does not match the listing mapping" }
        require(quote.source == "EODHD_US_DELAYED") {
            "Only a verified EODHD US delayed quote can approve this paper proposal"
        }
        require(quote.instrumentId.isNotBlank() && quote.marketId in setOf("XNAS", "XNYS") &&
            quote.currency == "USD" && quote.sessionOpen
        ) { "Quote approval requires an open, supported US listing" }
        require(quote.bidPrice.signum() > 0 && quote.askPrice >= quote.bidPrice &&
            quote.bidAvailableQuantity.signum() > 0 && quote.askAvailableQuantity.signum() > 0
        ) { "Quote approval requires valid bid/ask prices and displayed sizes" }
        require(quote.observedAtEpochMillis == minOf(
            quote.bidObservedAtEpochMillis,
            quote.askObservedAtEpochMillis
        )) { "Quote observation timestamp must be the oldest side timestamp" }

        return JSONObject()
            .put("schemaVersion", SCHEMA_VERSION)
            .put("source", quote.source)
            .put("listingId", target.listingId)
            .put("instrumentId", quote.instrumentId)
            .put("providerSymbol", target.providerSymbol)
            .put("providerExchange", target.providerExchange)
            .put("timezone", target.timezone)
            .put("marketId", quote.marketId)
            .put("currency", quote.currency)
            .put("bidPrice", quote.bidPrice.toPlainString())
            .put("askPrice", quote.askPrice.toPlainString())
            .put("bidAvailableQuantity", quote.bidAvailableQuantity.toPlainString())
            .put("askAvailableQuantity", quote.askAvailableQuantity.toPlainString())
            .put("bidObservedAtEpochMillis", quote.bidObservedAtEpochMillis)
            .put("askObservedAtEpochMillis", quote.askObservedAtEpochMillis)
            .put("observedAtEpochMillis", quote.observedAtEpochMillis)
            .put("sessionClosesAtEpochMillis", quote.sessionClosesAtEpochMillis)
            .put("maxQuoteAgeMillis", policy.maxQuoteAgeMillis)
            .put("slippageBps", policy.slippageBps.toPlainString())
            .put("fixedFee", policy.fixedFee.toPlainString())
            .put("proportionalFeeRate", policy.proportionalFeeRate.toPlainString())
            .toString()
    }
}
