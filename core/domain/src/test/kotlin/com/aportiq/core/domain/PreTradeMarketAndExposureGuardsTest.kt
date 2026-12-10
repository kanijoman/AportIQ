package com.aportiq.core.domain

import org.junit.Assert.assertEquals
import org.junit.Test

/** Market quality (spread, liquidity, duplicates, provenance) and projected exposure by quote currency and class. */
class PreTradeMarketAndExposureGuardsTest : PreTradeEvaluatorFixture() {
    @Test
    fun rejectsMarketQualityObservationFromAnotherSourceThanThePolicy() {
        assertRejected(
            request(marketQuality = MarketQualitySnapshot(
                sourceId = "untrusted-feed",
                observedAtEpochMillis = 9_900L,
                spreadBps = bd("10"),
                averageDailyTradedValueBaseCurrency = bd("100000"),
                duplicateOpenOrderExists = false
            )),
            PreTradeRejectionReason.MARKET_QUALITY_SOURCE_MISMATCH
        )
    }

    @Test
    fun rejectsStaleAndFutureMarketQualityObservations() {
        assertRejected(
            request(marketQuality = MarketQualitySnapshot(
                sourceId = "exchange-feed",
                observedAtEpochMillis = 8_999L,
                spreadBps = bd("10"),
                averageDailyTradedValueBaseCurrency = bd("100000"),
                duplicateOpenOrderExists = false
            )),
            PreTradeRejectionReason.STALE_MARKET_QUALITY_DATA
        )
        assertRejected(
            request(marketQuality = MarketQualitySnapshot(
                sourceId = "exchange-feed",
                observedAtEpochMillis = now + 1,
                spreadBps = bd("10"),
                averageDailyTradedValueBaseCurrency = bd("100000"),
                duplicateOpenOrderExists = false
            )),
            PreTradeRejectionReason.INVALID_MARKET_QUALITY_DATA
        )
    }

    @Test
    fun acceptsMarketQualityObservationAtTheExactMaximumAgeBoundary() {
        val result = PreTradeRiskEvaluator.evaluate(
            request(marketQuality = MarketQualitySnapshot(
                sourceId = "exchange-feed",
                observedAtEpochMillis = 9_000L,
                spreadBps = bd("10"),
                averageDailyTradedValueBaseCurrency = bd("100000"),
                duplicateOpenOrderExists = false
            ))
        )
        assertEquals(PreTradeDecisionStatus.APPROVED, result.status)
    }

    @Test
    fun rejectsMarketQualityPolicyWithoutValidVersionedProvenance() {
        val invalid = riskSnapshot.copy(
            marketQualityGuardrails = MarketQualityGuardrails(
                policyId = " ",
                version = 0,
                sourceId = " ",
                expectedMarketDataSourceId = " ",
                maxSpreadBps = bd("20"),
                minimumAverageDailyTradedValueBaseCurrency = bd("50000")
            )
        )
        assertRejected(request(riskSnapshot = invalid), PreTradeRejectionReason.INVALID_MARKET_QUALITY_POLICY)
    }

    @Test
    fun rejectsMissingMarketQualityPolicyAndMissingLiquidityOrDuplicateData() {
        assertRejected(
            request(riskSnapshot = riskSnapshot.copy(marketQualityGuardrails = null)),
            PreTradeRejectionReason.MARKET_QUALITY_POLICY_MISSING
        )
        assertRejected(
            request(marketQuality = MarketQualitySnapshot(
                sourceId = "exchange-feed",
                observedAtEpochMillis = 9_900L,
                spreadBps = null,
                averageDailyTradedValueBaseCurrency = bd("100000"),
                duplicateOpenOrderExists = false
            )),
            PreTradeRejectionReason.MARKET_LIQUIDITY_DATA_MISSING
        )
        assertRejected(
            request(marketQuality = MarketQualitySnapshot(
                sourceId = "exchange-feed",
                observedAtEpochMillis = 9_900L,
                spreadBps = bd("10"),
                averageDailyTradedValueBaseCurrency = null,
                duplicateOpenOrderExists = false
            )),
            PreTradeRejectionReason.MARKET_LIQUIDITY_DATA_MISSING
        )
        assertRejected(
            request(marketQuality = MarketQualitySnapshot(
                sourceId = "exchange-feed",
                observedAtEpochMillis = 9_900L,
                spreadBps = bd("10"),
                averageDailyTradedValueBaseCurrency = bd("100000"),
                duplicateOpenOrderExists = null
            )),
            PreTradeRejectionReason.DUPLICATE_ORDER_STATUS_UNKNOWN
        )
    }

    @Test
    fun rejectsExcessiveSpreadInsufficientLiquidityAndDuplicateOpenOrder() {
        val policy = MarketQualityGuardrails(
            policyId = "market-quality-eu-v1",
            version = 1,
            sourceId = "risk-policy-registry",
            expectedMarketDataSourceId = "exchange-feed",
            maxSpreadBps = bd("20"),
            minimumAverageDailyTradedValueBaseCurrency = bd("50000")
        )
        val snapshot = riskSnapshot.copy(marketQualityGuardrails = policy)
        assertRejected(
            request(
                riskSnapshot = snapshot,
                marketQuality = MarketQualitySnapshot(
                    sourceId = "exchange-feed",
                    observedAtEpochMillis = 9_900L,
                    spreadBps = bd("20.01"),
                    averageDailyTradedValueBaseCurrency = bd("100000"),
                    duplicateOpenOrderExists = false
                )
            ),
            PreTradeRejectionReason.SPREAD_LIMIT_EXCEEDED
        )
        assertRejected(
            request(
                riskSnapshot = snapshot,
                marketQuality = MarketQualitySnapshot(
                    sourceId = "exchange-feed",
                    observedAtEpochMillis = 9_900L,
                    spreadBps = bd("10"),
                    averageDailyTradedValueBaseCurrency = bd("49999.99"),
                    duplicateOpenOrderExists = false
                )
            ),
            PreTradeRejectionReason.INSUFFICIENT_MARKET_LIQUIDITY
        )
        assertRejected(
            request(
                riskSnapshot = snapshot,
                marketQuality = MarketQualitySnapshot(
                    sourceId = "exchange-feed",
                    observedAtEpochMillis = 9_900L,
                    spreadBps = bd("10"),
                    averageDailyTradedValueBaseCurrency = bd("100000"),
                    duplicateOpenOrderExists = true
                )
            ),
            PreTradeRejectionReason.DUPLICATE_ORDER
        )
    }

    @Test
    fun approvesOnlyWhenMarketQualityIsWithinPolicyAndNoDuplicateExists() {
        val snapshot = riskSnapshot.copy(
            marketQualityGuardrails = MarketQualityGuardrails(
                policyId = "market-quality-eu-v1",
                version = 1,
                sourceId = "risk-policy-registry",
                expectedMarketDataSourceId = "exchange-feed",
                maxSpreadBps = bd("20"),
                minimumAverageDailyTradedValueBaseCurrency = bd("50000")
            )
        )
        val result = PreTradeRiskEvaluator.evaluate(
            request(
                riskSnapshot = snapshot,
                marketQuality = MarketQualitySnapshot(
                    sourceId = "exchange-feed",
                    observedAtEpochMillis = 9_900L,
                    spreadBps = bd("20"),
                    averageDailyTradedValueBaseCurrency = bd("50000"),
                    duplicateOpenOrderExists = false
                )
            )
        )
        assertEquals(PreTradeDecisionStatus.APPROVED, result.status)
    }

    @Test
    fun rejectsMissingOrExcessiveProjectedCurrencyExposure() {
        val missing = state().copy(projectedExposureByQuoteCurrencyBaseCurrency = null)
        assertRejected(
            request(state = missing),
            PreTradeRejectionReason.CURRENCY_EXPOSURE_DATA_MISSING
        )
        val excessive = state().copy(
            projectedExposureByQuoteCurrencyBaseCurrency = mapOf("EUR" to bd("6001"))
        )
        assertRejected(
            request(state = excessive),
            PreTradeRejectionReason.CURRENCY_EXPOSURE_LIMIT_EXCEEDED
        )
    }

    @Test
    fun validatesQuoteCurrencyExposureKeysAndAllowsWithinLimit() {
        val valid = request(
            state = state().copy(
                projectedExposureByQuoteCurrencyBaseCurrency = mapOf("EUR" to bd("6000"))
            )
        )
        assertEquals(PreTradeDecisionStatus.APPROVED, PreTradeRiskEvaluator.evaluate(valid).status)
        val malformed = state().copy(
            projectedExposureByQuoteCurrencyBaseCurrency = mapOf("eur" to bd("100"))
        )
        assertRejected(
            request(state = malformed),
            PreTradeRejectionReason.INVALID_CURRENCY_EXPOSURE_DATA
        )
    }


    @Test
    fun rejectsMissingAssetClassPolicyClassificationAndExposureData() {
        assertRejected(
            request(riskSnapshot = riskSnapshot.copy(assetClassExposureGuardrails = null)),
            PreTradeRejectionReason.ASSET_CLASS_EXPOSURE_POLICY_MISSING
        )
        assertRejected(
            request(instrumentClassification = null),
            PreTradeRejectionReason.ASSET_CLASS_CLASSIFICATION_MISSING
        )
        assertRejected(
            request(state = state().copy(projectedExposureByAssetClassBaseCurrency = null)),
            PreTradeRejectionReason.ASSET_CLASS_EXPOSURE_DATA_MISSING
        )
        assertRejected(
            request(state = state().copy(projectedExposureByAssetClassBaseCurrency = emptyMap())),
            PreTradeRejectionReason.ASSET_CLASS_EXPOSURE_DATA_MISSING
        )
    }

    @Test
    fun rejectsUnverifiedFutureExpiredOrIncompatibleAssetClassMetadata() {
        assertRejected(
            request(instrumentClassification = verifiedClassification.copy(sourceId = " ")),
            PreTradeRejectionReason.INVALID_ASSET_CLASS_CLASSIFICATION
        )
        assertRejected(
            request(instrumentClassification = verifiedClassification.copy(taxonomyVersion = "unknown")),
            PreTradeRejectionReason.INVALID_ASSET_CLASS_CLASSIFICATION
        )
        assertRejected(
            request(instrumentClassification = verifiedClassification.copy(verifiedAtEpochMillis = now + 1)),
            PreTradeRejectionReason.INVALID_ASSET_CLASS_CLASSIFICATION
        )
        // An old verification is still valid (#207, R5); what invalidates it is its effective interval ending.
        assertRejected(
            request(instrumentClassification = verifiedClassification.copy(validToEpochMillis = now)),
            PreTradeRejectionReason.INVALID_ASSET_CLASS_CLASSIFICATION
        )
    }

    @Test
    fun rejectsExcessiveOrInvalidProjectedAssetClassExposure() {
        assertRejected(
            request(
                state = state().copy(
                    projectedExposureByAssetClassBaseCurrency = assetClassExposureWithEquity("6001")
                )
            ),
            PreTradeRejectionReason.ASSET_CLASS_EXPOSURE_LIMIT_EXCEEDED
        )
        assertRejected(
            request(
                state = state().copy(
                    projectedExposureByAssetClassBaseCurrency = assetClassExposureWithEquity("-1")
                )
            ),
            PreTradeRejectionReason.INVALID_ASSET_CLASS_EXPOSURE_DATA
        )
        assertRejected(
            request(
                riskSnapshot = riskSnapshot.copy(
                    assetClassExposureGuardrails = AssetClassExposureGuardrails(
                        maxExposurePct = bd("1.01"),
                        taxonomyVersion = "aportiq-1"
                    )
                )
            ),
            PreTradeRejectionReason.INVALID_ASSET_CLASS_EXPOSURE_DATA
        )
    }

    @Test
    fun approvesProjectedAssetClassExposureAtTheConfiguredBoundary() {
        val result = PreTradeRiskEvaluator.evaluate(
            request(
                state = state().copy(
                    projectedExposureByAssetClassBaseCurrency = assetClassExposureWithEquity("6000")
                )
            )
        )
        assertEquals(PreTradeDecisionStatus.APPROVED, result.status)
    }


    @Test
    fun rejectsIncompleteAssetClassBreakdownAndExposureAboveLimitInAnotherClass() {
        val complete = state().projectedExposureByAssetClassBaseCurrency!!
        assertRejected(
            request(state = state().copy(
                projectedExposureByAssetClassBaseCurrency = complete - AssetClass.COMMODITY
            )),
            PreTradeRejectionReason.ASSET_CLASS_EXPOSURE_DATA_MISSING
        )
        assertRejected(
            request(state = state().copy(
                projectedExposureByAssetClassBaseCurrency = complete.toMutableMap().apply {
                    put(AssetClass.FIXED_INCOME, bd("6001"))
                }
            )),
            PreTradeRejectionReason.ASSET_CLASS_EXPOSURE_LIMIT_EXCEEDED
        )
    }

    private fun assetClassExposureWithEquity(equity: String) =
        state().projectedExposureByAssetClassBaseCurrency!!.toMutableMap().apply { put(AssetClass.EQUITY, bd(equity)) }
}
