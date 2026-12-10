package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/** Shared builders of pre-trade evaluation inputs: a request that passes every guard unless a test changes it. */
abstract class PreTradeEvaluatorFixture {
    protected val now = 10_000L
    protected val guardrails = RiskGuardrails(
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
    protected val profile = RiskProfile(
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
    protected val riskSnapshot = RiskProfileSnapshot(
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

    protected val verifiedClassification = VerifiedAssetClassification(
        instrumentId = "instrument-1",
        assetClass = AssetClass.EQUITY,
        taxonomyVersion = "aportiq-1",
        sourceId = "instrument-master-v1",
        verifiedAtEpochMillis = 9_800L
    )

    protected fun signal(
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

    protected fun proposal(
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

    protected fun state(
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
        // Reconciled with the portfolio and quote-currency projections: every held unit is classified as equity.
        projectedExposureByAssetClassBaseCurrency =
            AssetClass.entries.associateWith { BigDecimal.ZERO } + (AssetClass.EQUITY to bd("2500")),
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

    protected fun request(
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
        origin = ProposalOrigin.STRATEGY,
        signal = signal,
        riskSnapshot = riskSnapshot,
        proposal = proposal,
        portfolioState = state,
        evaluatedAtEpochMillis = evaluatedAt,
        marketQuality = marketQuality,
        instrumentClassification = instrumentClassification
    )

    protected fun assertRejected(
        request: PreTradeEvaluationRequest,
        expectedReason: PreTradeRejectionReason
    ) {
        val result = PreTradeRiskEvaluator.evaluate(request)
        assertEquals(PreTradeDecisionStatus.REJECTED, result.status)
        assertTrue("Expected reason $expectedReason in ${result.reasons}", result.reasons.contains(expectedReason))
    }

    protected fun reasons(vararg names: String) = names.map { PreTradeRejectionReason.valueOf(it) }

    protected fun bd(value: String) = BigDecimal(value)
}
