package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreTradeRiskEvaluatorTest {
    private val now = 10_000L
    private val guardrails = RiskGuardrails(
        maxRiskPerTradePct = bd("0.02"),
        maxOrderExposurePct = bd("0.20"),
        maxInstrumentExposurePct = bd("0.25"),
        maxPortfolioExposurePct = bd("0.80"),
        maxDailyLossPct = bd("0.03"),
        maxDrawdownPct = bd("0.15"),
        maxDataAgeMillis = 2_000,
        maxPriceDeviationBps = bd("50"),
        maxOrdersPerWindow = 10,
        orderWindowMillis = 86_400_000
    )
    private val profile = RiskProfile(
        profileId = "balanced-eod",
        version = 7,
        status = RiskProfileStatus.ACTIVE,
        portfolioId = "portfolio-1",
        strategyId = "mean-reversion",
        baseCurrency = "EUR",
        maxRiskPerTradePct = bd("0.01"),
        maxOrderExposurePct = bd("0.10"),
        maxInstrumentExposurePct = bd("0.15"),
        maxPortfolioExposurePct = bd("0.60"),
        maxDailyLossPct = bd("0.02"),
        maxDrawdownPct = bd("0.10"),
        maxDataAgeMillis = 1_000,
        maxPriceDeviationBps = bd("25"),
        maxOrdersPerWindow = 5,
        orderWindowMillis = 86_400_000,
        profitTargetPct = bd("0.04"),
        profitTargetNetOfCosts = true
    )
    private val riskSnapshot = RiskProfileSnapshot(
        profile = profile,
        guardrails = guardrails,
        evaluatedAtEpochMillis = 9_000L,
        exposureGuardrails = ExposureGuardrails(maxQuoteCurrencyExposurePct = bd("0.60")),
        marketQualityGuardrails = MarketQualityGuardrails(
            policyId = "market-quality-eu-v1",
            version = 1,
            sourceId = "risk-policy-registry",
            expectedMarketDataSourceId = "exchange-feed",
            maxSpreadBps = bd("20"),
            minimumAverageDailyTradedValueBaseCurrency = bd("50000")
        ),
        assetClassExposureGuardrails = AssetClassExposureGuardrails(
            maxExposurePct = bd("0.60"),
            taxonomyVersion = "aportiq-1"
        )
    )

    private val verifiedClassification = VerifiedAssetClassification(
        instrumentId = "instrument-1",
        assetClass = AssetClass.EQUITY,
        taxonomyVersion = "aportiq-1",
        sourceId = "instrument-master-v1",
        verifiedAtEpochMillis = 9_800L
    )

    private fun signal(
        action: SignalAction = SignalAction.BUY,
        validUntil: Long = 20_000L,
        portfolioId: String = "portfolio-1",
        instrumentId: String = "instrument-1",
        strategyId: String = "mean-reversion",
        currency: String = "EUR"
    ) = StrategySignal(
        schemaVersion = StrategySignal.CURRENT_SCHEMA_VERSION,
        signalId = "signal-1",
        evaluationId = "evaluation-1",
        portfolioId = portfolioId,
        instrumentId = instrumentId,
        action = action,
        strategyId = strategyId,
        strategyVersion = "2.1.0",
        generatedAtEpochMillis = 9_500L,
        validUntilEpochMillis = validUntil,
        horizon = SignalHorizon.END_OF_DAY,
        referencePrice = bd("100"),
        currency = currency,
        priceObservedAtEpochMillis = 9_400L,
        rationale = "Test rationale",
        assumptions = listOf("Market data is representative"),
        evidence = listOf(
            SignalEvidence("momentum", bd("0.1"), "ratio", "test", 9_400L, "Positive momentum")
        ),
        invalidationConditions = listOf(
            SignalInvalidation("momentum-break", "Momentum turns negative", bd("0"), "ratio")
        )
    )

    private fun proposal(
        side: ProposedOrderSide = ProposedOrderSide.BUY,
        quantity: String = "5",
        limitPrice: String = "100.25",
        orderValue: String? = null,
        costs: String = "2",
        estimatedLoss: String = "50",
        currency: String = "EUR",
        fxToBase: String = "1",
        listingId: String = "listing-1"
    ) = ProposedOrder(
        proposalId = "proposal-1",
        instrumentId = "instrument-1",
        listingId = listingId,
        side = side,
        quantity = bd(quantity),
        limitPrice = bd(limitPrice),
        currency = currency,
        fxRateToBaseCurrency = bd(fxToBase),
        orderValueBaseCurrency = orderValue?.let(::bd) ?: bd(quantity).multiply(bd(limitPrice)).multiply(bd(fxToBase)),
        estimatedCostsBaseCurrency = bd(costs),
        estimatedLossBaseCurrency = bd(estimatedLoss)
    )

    private fun state(
        portfolioId: String = "portfolio-1",
        equity: String = "10000",
        cash: String = "2000",
        availableQuantity: String = "10",
        projectedInstrumentExposure: String = "500",
        projectedPortfolioExposure: String = "2500",
        dailyLoss: String = "20",
        drawdown: String = "0.03",
        orders: Int = 1,
        latestPrice: String = "100",
        latestPriceAt: Long = 9_900L,
        valuationAt: Long = 9_950L,
        killSwitch: Boolean = false,
        marketOpen: Boolean = true,
        baseCurrency: String = "EUR"
    ) = PreTradePortfolioState(
        portfolioId = portfolioId,
        baseCurrency = baseCurrency,
        equityBaseCurrency = bd(equity),
        availableCashBaseCurrency = bd(cash),
        availableInstrumentQuantity = bd(availableQuantity),
        projectedExposureByQuoteCurrencyBaseCurrency = mapOf("EUR" to bd("2500")),
        projectedExposureByAssetClassBaseCurrency = AssetClass.values().associateWith { bd("2500") },
        projectedInstrumentExposureBaseCurrency = bd(projectedInstrumentExposure),
        projectedPortfolioExposureBaseCurrency = bd(projectedPortfolioExposure),
        dailyLossBaseCurrency = bd(dailyLoss),
        drawdownFraction = bd(drawdown),
        ordersInWindow = orders,
        latestMarketPrice = bd(latestPrice),
        latestMarketPriceListingId = "listing-1",
        latestMarketPriceCurrency = "EUR",
        latestMarketPriceObservedAtEpochMillis = latestPriceAt,
        valuationAsOfEpochMillis = valuationAt,
        killSwitchActive = killSwitch,
        marketOpen = marketOpen
    )

    private fun request(
        signal: StrategySignal = signal(),
        proposal: ProposedOrder = proposal(),
        state: PreTradePortfolioState = state(),
        evaluatedAt: Long = now,
        riskSnapshot: RiskProfileSnapshot = this.riskSnapshot,
        instrumentClassification: VerifiedAssetClassification? = verifiedClassification,
        marketQuality: MarketQualitySnapshot = MarketQualitySnapshot(
            sourceId = "exchange-feed",
            observedAtEpochMillis = 9_900L,
            spreadBps = bd("10"),
            averageDailyTradedValueBaseCurrency = bd("100000"),
            duplicateOpenOrderExists = false
        )
    ) = PreTradeEvaluationRequest(
        signal = signal,
        riskSnapshot = riskSnapshot,
        proposal = proposal,
        portfolioState = state,
        evaluatedAtEpochMillis = evaluatedAt,
        marketQuality = marketQuality,
        instrumentClassification = instrumentClassification
    )

    @Test
    fun approvesProposalWithinEveryConfiguredLimitAndRetainsProfileVersion() {
        val result = PreTradeRiskEvaluator.evaluate(request())

        assertEquals(PreTradeDecisionStatus.APPROVED, result.status)
        assertTrue(result.reasons.isEmpty())
        assertEquals("balanced-eod", result.riskSnapshot.profileId)
        assertEquals(7, result.riskSnapshot.profileVersion)
        assertEquals("proposal-1", result.proposalId)
        assertEquals(now, result.evaluatedAtEpochMillis)
    }

    @Test
    fun rejectsExpiredOrFutureGeneratedSignals() {
        assertRejected(request(signal = signal(validUntil = now)), PreTradeRejectionReason.SIGNAL_EXPIRED)
        assertRejected(
            request(signal = signal().copy(generatedAtEpochMillis = now + 1)),
            PreTradeRejectionReason.INVALID_SIGNAL
        )
    }

    @Test
    fun rejectsSignalThatDoesNotMatchPortfolioInstrumentOrStrategy() {
        assertRejected(
            request(signal = signal(portfolioId = "portfolio-2")),
            PreTradeRejectionReason.SIGNAL_SCOPE_MISMATCH
        )
        assertRejected(
            request(signal = signal(instrumentId = "instrument-2")),
            PreTradeRejectionReason.SIGNAL_SCOPE_MISMATCH
        )
        assertRejected(
            request(signal = signal(strategyId = "trend-following")),
            PreTradeRejectionReason.SIGNAL_SCOPE_MISMATCH
        )
    }

    @Test
    fun rejectsPortfolioStateThatBelongsToAnotherPortfolio() {
        assertRejected(
            request(state = state(portfolioId = "portfolio-2")),
            PreTradeRejectionReason.PORTFOLIO_SCOPE_MISMATCH
        )
    }

    @Test
    fun rejectsVerifiedClassificationThatBelongsToAnotherInstrument() {
        assertRejected(
            request(instrumentClassification = verifiedClassification.copy(instrumentId = "instrument-2")),
            PreTradeRejectionReason.INSTRUMENT_CLASSIFICATION_SCOPE_MISMATCH
        )
    }

    @Test
    fun rejectsHoldSignalsAndSideMismatch() {
        assertRejected(
            request(signal = signal(action = SignalAction.HOLD)),
            PreTradeRejectionReason.UNSUPPORTED_SIGNAL_ACTION
        )
        assertRejected(
            request(proposal = proposal(side = ProposedOrderSide.SELL)),
            PreTradeRejectionReason.SIGNAL_SIDE_MISMATCH
        )
    }

    @Test
    fun rejectsKillSwitchClosedMarketAndCurrencyMismatch() {
        assertRejected(
            request(state = state(killSwitch = true)),
            PreTradeRejectionReason.KILL_SWITCH_ACTIVE
        )
        assertRejected(
            request(state = state(marketOpen = false)),
            PreTradeRejectionReason.MARKET_CLOSED
        )
        assertRejected(
            request(state = state(baseCurrency = "USD")),
            PreTradeRejectionReason.CURRENCY_MISMATCH
        )
        assertRejected(
            request(signal = signal(currency = "USD")),
            PreTradeRejectionReason.CURRENCY_MISMATCH
        )
    }

    @Test
    fun rejectsStaleOrFutureMarketAndPortfolioValuationData() {
        assertRejected(
            request(state = state(latestPriceAt = now - 1_001)),
            PreTradeRejectionReason.STALE_MARKET_DATA
        )
        assertRejected(
            request(state = state(latestPriceAt = now + 1)),
            PreTradeRejectionReason.INVALID_MARKET_DATA
        )
        assertRejected(
            request(state = state(valuationAt = now - 1_001)),
            PreTradeRejectionReason.STALE_PORTFOLIO_VALUATION
        )
        assertRejected(
            request(state = state(valuationAt = now + 1)),
            PreTradeRejectionReason.INVALID_PORTFOLIO_VALUATION
        )
    }


    @Test
    fun rejectsStaleSignalReferencePriceAndMissingEstimatedLoss() {
        assertRejected(
            request(signal = signal().copy(priceObservedAtEpochMillis = 8_500L)),
            PreTradeRejectionReason.STALE_MARKET_DATA
        )
        assertRejected(
            request(proposal = proposal(estimatedLoss = "0")),
            PreTradeRejectionReason.INVALID_PROPOSAL
        )
    }

    @Test
    fun rejectsMarketOrLimitPriceOutsideConfiguredDeviation() {
        assertRejected(
            request(state = state(latestPrice = "101")),
            PreTradeRejectionReason.PRICE_DEVIATION_EXCEEDED
        )
        assertRejected(
            request(proposal = proposal(limitPrice = "101")),
            PreTradeRejectionReason.PRICE_DEVIATION_EXCEEDED
        )
    }

    @Test
    fun rejectsOrderRiskAndExposureLimitsIndependently() {
        assertRejected(
            request(proposal = proposal(estimatedLoss = "101")),
            PreTradeRejectionReason.TRADE_RISK_LIMIT_EXCEEDED
        )
        assertRejected(
            request(proposal = proposal(orderValue = "1001")),
            PreTradeRejectionReason.ORDER_EXPOSURE_LIMIT_EXCEEDED
        )
        assertRejected(
            request(state = state(projectedInstrumentExposure = "1501")),
            PreTradeRejectionReason.INSTRUMENT_EXPOSURE_LIMIT_EXCEEDED
        )
        assertRejected(
            request(state = state(projectedPortfolioExposure = "6001")),
            PreTradeRejectionReason.PORTFOLIO_EXPOSURE_LIMIT_EXCEEDED
        )
    }

    @Test
    fun rejectsDailyLossDrawdownAndOrderFrequencyLimits() {
        assertRejected(
            request(state = state(dailyLoss = "151"), proposal = proposal(estimatedLoss = "50")),
            PreTradeRejectionReason.DAILY_LOSS_LIMIT_EXCEEDED
        )
        assertRejected(
            request(state = state(drawdown = "0.101")),
            PreTradeRejectionReason.DRAWDOWN_LIMIT_EXCEEDED
        )
        assertRejected(
            request(state = state(orders = 5)),
            PreTradeRejectionReason.ORDER_FREQUENCY_LIMIT_EXCEEDED
        )
    }

    @Test
    fun rejectsInsufficientCashAndInsufficientSellQuantity() {
        assertRejected(
            request(state = state(cash = "501")),
            PreTradeRejectionReason.INSUFFICIENT_CASH
        )
        assertRejected(
            request(
                signal = signal(action = SignalAction.SELL),
                proposal = proposal(side = ProposedOrderSide.SELL, quantity = "11")
            ),
            PreTradeRejectionReason.INSUFFICIENT_POSITION
        )
    }

    @Test
    fun rejectsMalformedNegativeAndInconsistentEvaluationInputs() {
        assertRejected(
            request(proposal = proposal(quantity = "0")),
            PreTradeRejectionReason.INVALID_PROPOSAL
        )
        assertRejected(
            request(proposal = proposal(orderValue = "-1")),
            PreTradeRejectionReason.INVALID_PROPOSAL
        )
        assertRejected(
            request(state = state(equity = "0")),
            PreTradeRejectionReason.INVALID_PORTFOLIO_STATE
        )
        assertRejected(
            request(evaluatedAt = riskSnapshot.evaluatedAtEpochMillis - 1),
            PreTradeRejectionReason.INVALID_EVALUATION_TIME
        )
        assertRejected(
            request(proposal = proposal(currency = "USD")),
            PreTradeRejectionReason.CURRENCY_MISMATCH
        )
    }

    @Test
    fun returnsAllApplicableRejectionReasonsWithoutApprovingPartialChecks() {
        val result = PreTradeRiskEvaluator.evaluate(
            request(
                state = state(killSwitch = true, marketOpen = false, cash = "0"),
                proposal = proposal(orderValue = "1001", estimatedLoss = "101")
            )
        )

        assertEquals(PreTradeDecisionStatus.REJECTED, result.status)
        assertFalse(result.reasons.isEmpty())
        assertTrue(result.reasons.contains(PreTradeRejectionReason.KILL_SWITCH_ACTIVE))
        assertTrue(result.reasons.contains(PreTradeRejectionReason.MARKET_CLOSED))
        assertTrue(result.reasons.contains(PreTradeRejectionReason.INSUFFICIENT_CASH))
        assertTrue(result.reasons.contains(PreTradeRejectionReason.TRADE_RISK_LIMIT_EXCEEDED))
        assertTrue(result.reasons.contains(PreTradeRejectionReason.ORDER_EXPOSURE_LIMIT_EXCEEDED))
    }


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
                    projectedExposureByAssetClassBaseCurrency = state().projectedExposureByAssetClassBaseCurrency!!.toMutableMap().apply { put(AssetClass.EQUITY, bd("6001")) }
                )
            ),
            PreTradeRejectionReason.ASSET_CLASS_EXPOSURE_LIMIT_EXCEEDED
        )
        assertRejected(
            request(
                state = state().copy(
                    projectedExposureByAssetClassBaseCurrency = state().projectedExposureByAssetClassBaseCurrency!!.toMutableMap().apply { put(AssetClass.EQUITY, bd("-1")) }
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
                    projectedExposureByAssetClassBaseCurrency = state().projectedExposureByAssetClassBaseCurrency!!.toMutableMap().apply { put(AssetClass.EQUITY, bd("6000")) }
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


    @Test
    fun acceptsMarketAndValuationDataAtTheExactMaximumAgeBoundary() {
        val result = PreTradeRiskEvaluator.evaluate(
            request(
                signal = signal().copy(priceObservedAtEpochMillis = 9_000L),
                state = state(latestPriceAt = 9_000L, valuationAt = 9_000L)
            )
        )

        assertEquals(PreTradeDecisionStatus.APPROVED, result.status)
    }

    @Test
    fun acceptsVerifiedClassificationAtTheExactMaximumAgeBoundary() {
        val result = PreTradeRiskEvaluator.evaluate(
            request(
                instrumentClassification = verifiedClassification.copy(verifiedAtEpochMillis = 9_000L)
            )
        )

        assertEquals(PreTradeDecisionStatus.APPROVED, result.status)
    }

    @Test
    fun enforcesPriceDeviationStrictlyAboveTheConfiguredBoundary() {
        val atBoundary = PreTradeRiskEvaluator.evaluate(
            request(
                state = state(latestPrice = "100.25"),
                proposal = proposal(limitPrice = "100.25")
            )
        )
        assertEquals(PreTradeDecisionStatus.APPROVED, atBoundary.status)

        assertRejected(
            request(
                state = state(latestPrice = "100.2501"),
                proposal = proposal(limitPrice = "100.2501")
            ),
            PreTradeRejectionReason.PRICE_DEVIATION_EXCEEDED
        )
    }

    @Test
    fun acceptsDailyLossExactlyAtTheConfiguredLimit() {
        val result = PreTradeRiskEvaluator.evaluate(
            request(
                state = state(dailyLoss = "150"),
                proposal = proposal(estimatedLoss = "50")
            )
        )

        assertEquals(PreTradeDecisionStatus.APPROVED, result.status)
    }

    /** #207 (R4): an invalid risk profile was reported as an invalid signal. */
    @Test
    fun invalidRiskProfileIsReportedAsSuchAndNotAsAnInvalidSignalRegression() {
        val disabled = riskSnapshot.copy(profile = profile.copy(status = RiskProfileStatus.DISABLED))
        val result = PreTradeRiskEvaluator.evaluate(request(riskSnapshot = disabled))

        assertEquals(listOf(PreTradeRejectionReason.INVALID_RISK_PROFILE), result.reasons)
    }

    /** #207 (R5): a classification expired with the maximum age of market data (seconds) instead of its validity. */
    @Test
    fun classificationIsJudgedByItsValidityNotByTheMarketDataAgeRegression() {
        val verifiedLongAgo = verifiedClassification.copy(verifiedAtEpochMillis = 1_000L, validFromEpochMillis = 1_000L)
        assertEquals(
            PreTradeDecisionStatus.APPROVED,
            PreTradeRiskEvaluator.evaluate(request(instrumentClassification = verifiedLongAgo)).status
        )
        val notYetEffective = verifiedClassification.copy(validFromEpochMillis = now + 1)
        val alreadyExpired = verifiedLongAgo.copy(validToEpochMillis = now)
        val notYetKnown = verifiedClassification.copy(verifiedAtEpochMillis = now + 1, validFromEpochMillis = 0L)
        for (classification in listOf(notYetEffective, alreadyExpired, notYetKnown)) {
            assertRejected(
                request(instrumentClassification = classification),
                PreTradeRejectionReason.INVALID_ASSET_CLASS_CLASSIFICATION
            )
        }
    }

    /** #207 (R6): the base-currency order value was trusted instead of reconciled with quantity, price and FX. */
    @Test
    fun orderValueMustReconcileWithQuantityLimitPriceAndFxRegression() {
        assertRejected(request(proposal = proposal(orderValue = "400")), PreTradeRejectionReason.ORDER_VALUE_MISMATCH)
        assertRejected(
            request(proposal = proposal(fxToBase = "1.1", orderValue = "551.375")),
            PreTradeRejectionReason.ORDER_VALUE_MISMATCH
        )
        val withinRounding = PreTradeRiskEvaluator.evaluate(request(proposal = proposal(orderValue = "501.254")))
        assertEquals(PreTradeDecisionStatus.APPROVED, withinRounding.status)
        assertRejected(
            request(proposal = proposal(listingId = " ")),
            PreTradeRejectionReason.INVALID_PROPOSAL
        )
    }

    /** #207 (R6): the market price carried no listing or currency, so a price of another listing could pass. */
    @Test
    fun marketPriceOfAnotherListingOrCurrencyIsRejectedRegression() {
        assertRejected(
            request(state = state().copy(latestMarketPriceListingId = "listing-2")),
            PreTradeRejectionReason.MARKET_DATA_SCOPE_MISMATCH
        )
        assertRejected(
            request(state = state().copy(latestMarketPriceCurrency = "USD")),
            PreTradeRejectionReason.MARKET_DATA_SCOPE_MISMATCH
        )
    }

    /** #207 (R7): the age of the risk-profile snapshot was never checked. */
    @Test
    fun staleRiskSnapshotIsRejectedRegression() {
        fun snapshotAt(at: Long) = request(riskSnapshot = riskSnapshot.copy(evaluatedAtEpochMillis = at))
        val result = PreTradeRiskEvaluator.evaluate(snapshotAt(8_999L))
        assertEquals(listOf(PreTradeRejectionReason.STALE_RISK_SNAPSHOT), result.reasons)
        val atLimit = PreTradeRiskEvaluator.evaluate(snapshotAt(9_000L))
        assertEquals(PreTradeDecisionStatus.APPROVED, atLimit.status)
    }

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

    private fun assertRejected(
        request: PreTradeEvaluationRequest,
        expectedReason: PreTradeRejectionReason
    ) {
        val result = PreTradeRiskEvaluator.evaluate(request)
        assertEquals(PreTradeDecisionStatus.REJECTED, result.status)
        assertTrue("Expected reason $expectedReason in ${result.reasons}", result.reasons.contains(expectedReason))
    }

    private fun reasons(vararg names: String) = names.map { PreTradeRejectionReason.valueOf(it) }

    private fun bd(value: String) = BigDecimal(value)
}
