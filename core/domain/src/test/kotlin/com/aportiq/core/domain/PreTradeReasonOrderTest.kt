package com.aportiq.core.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class PreTradeReasonOrderTest : PreTradeEvaluatorFixture() {
    /**
     * Characterization of the full rejection list, order included, for adversarial requests (#239): splitting
     * `evaluate` into rules must not add, drop or reorder any reason.
     */
    @Test
    fun rejectionReasonsAndTheirOrderAreStableForAdversarialRequests() {
        val wrongEverywhere = request(
            signal = signal(action = SignalAction.HOLD, validUntil = now, currency = "USD", instrumentId = "other")
                .copy(generatedAtEpochMillis = now + 1, priceObservedAtEpochMillis = 1L, referencePrice = bd("200")),
            proposal = proposal(quantity = "0", currency = "USD", orderValue = "1001", estimatedLoss = "101"),
            state = state(
                portfolioId = "other", killSwitch = true, marketOpen = false, cash = "0", drawdown = "0.5",
                orders = 9, dailyLoss = "500", latestPriceAt = 1L, valuationAt = 1L, availableQuantity = "0",
                projectedInstrumentExposure = "9000", projectedPortfolioExposure = "9900"
            ),
            instrumentClassification = null,
            marketQuality = MarketQualitySnapshot("other-feed", 1L, bd("30"), bd("10"), true)
        )
        val policiesMissing = request(
            riskSnapshot = riskSnapshot.copy(
                exposureGuardrails = null, marketQualityGuardrails = null, assetClassExposureGuardrails = null
            ),
            state = state().copy(
                projectedExposureByQuoteCurrencyBaseCurrency = null, projectedExposureByAssetClassBaseCurrency = null
            ),
            instrumentClassification = verifiedClassification.copy(instrumentId = "other"),
            marketQuality = MarketQualitySnapshot("exchange-feed", 9_900L, null, bd("-1"), null)
        )
        val malformed = request(
            evaluatedAt = -1L,
            proposal = proposal(side = ProposedOrderSide.SELL, quantity = "20", limitPrice = "-1", costs = "-1"),
            state = state(equity = "0", latestPrice = "0", drawdown = "2", orders = -1, baseCurrency = "usd"),
            instrumentClassification = verifiedClassification.copy(taxonomyVersion = "old")
        )

        assertEquals(
            reasons(
            "INVALID_SIGNAL",
            "SIGNAL_EXPIRED",
            "SIGNAL_SCOPE_MISMATCH",
            "UNSUPPORTED_SIGNAL_ACTION",
            "INVALID_PROPOSAL",
            "MARKET_DATA_SCOPE_MISMATCH",
            "PORTFOLIO_SCOPE_MISMATCH",
            "KILL_SWITCH_ACTIVE",
            "MARKET_CLOSED",
            "STALE_MARKET_QUALITY_DATA",
            "MARKET_QUALITY_SOURCE_MISMATCH",
            "DUPLICATE_ORDER",
            "SPREAD_LIMIT_EXCEEDED",
            "INSUFFICIENT_MARKET_LIQUIDITY",
            "STALE_MARKET_DATA",
            "STALE_PORTFOLIO_VALUATION",
            "PRICE_DEVIATION_EXCEEDED",
            "CURRENCY_EXPOSURE_DATA_MISSING",
            "ASSET_CLASS_CLASSIFICATION_MISSING",
            "TRADE_RISK_LIMIT_EXCEEDED",
            "ORDER_EXPOSURE_LIMIT_EXCEEDED",
            "INSTRUMENT_EXPOSURE_LIMIT_EXCEEDED",
            "PORTFOLIO_EXPOSURE_LIMIT_EXCEEDED",
            "DAILY_LOSS_LIMIT_EXCEEDED",
            "DRAWDOWN_LIMIT_EXCEEDED",
            "ORDER_FREQUENCY_LIMIT_EXCEEDED",
            "INSUFFICIENT_CASH"
            ),
            PreTradeRiskEvaluator.evaluate(wrongEverywhere).reasons
        )
        assertEquals(
            reasons(
                "MARKET_QUALITY_POLICY_MISSING",
                "MARKET_LIQUIDITY_DATA_MISSING",
                "INVALID_MARKET_QUALITY_DATA",
                "DUPLICATE_ORDER_STATUS_UNKNOWN",
                "CURRENCY_EXPOSURE_POLICY_MISSING",
                "CURRENCY_EXPOSURE_DATA_MISSING",
                "ASSET_CLASS_EXPOSURE_POLICY_MISSING",
                "INSTRUMENT_CLASSIFICATION_SCOPE_MISMATCH",
                "ASSET_CLASS_EXPOSURE_DATA_MISSING"
            ),
            PreTradeRiskEvaluator.evaluate(policiesMissing).reasons
        )
        assertEquals(
            reasons(
                "INVALID_EVALUATION_TIME",
                "INVALID_SIGNAL",
                "SIGNAL_SIDE_MISMATCH",
                "INVALID_PROPOSAL",
                "INVALID_PORTFOLIO_STATE",
                "INVALID_MARKET_DATA",
                "INVALID_PORTFOLIO_VALUATION",
                "CURRENCY_MISMATCH",
                "INVALID_MARKET_QUALITY_DATA",
                "INVALID_ASSET_CLASS_CLASSIFICATION",
                "DRAWDOWN_LIMIT_EXCEEDED",
                "INSUFFICIENT_POSITION"
            ),
            PreTradeRiskEvaluator.evaluate(malformed).reasons
        )
    }
}
