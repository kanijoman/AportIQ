package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** #292: the evaluator inputs are built from the point-in-time valuation, the daily snapshots and the paper quote. */
class PreTradeStateBuilderTest {
    private val hour = 3_600_000L
    private val day = 24 * hour
    private val evaluatedAt = 10 * day + 12 * hour

    private fun bd(value: String) = BigDecimal(value)
    private fun assertAmount(expected: String, actual: BigDecimal?) =
        assertEquals("expected $expected but was $actual", 0, bd(expected).compareTo(requireNotNull(actual)))

    private val valuation = PortfolioPerformanceSnapshot(
        baseCurrency = "EUR", valuationAtEpochMillis = evaluatedAt, fxSelectionPolicyVersion = "fx-1",
        cashValueBase = bd("13000"), marketValueBase = bd("7000"), totalEquityBase = bd("20000"),
        openCostBasisBase = bd("6000"), realizedPnlBase = BigDecimal.ZERO, unrealizedPnlBase = bd("1000"),
        feesBase = BigDecimal.ZERO, externalFlowsBase = bd("14000"),
        marketDataUsed = listOf(
            MarketPriceObservation(
                instrumentId = "ABC", currency = "USD", price = bd("100"), observedAtEpochMillis = 9 * day + 20 * hour,
                source = "EODHD", basis = MarketPriceBasis.RAW, receivedAtEpochMillis = 9 * day + 21 * hour,
                listingId = "listing-xnas"
            )
        ),
        fxDataUsed = listOf(
            FxObservation("EUR", "USD", bd("1.1111"), 9 * day, "ECB", receivedAtEpochMillis = 9 * day + 16 * hour)
        ),
        positionExposuresBase = listOf(
            PositionExposureValue("ABC", "listing-xnas", "USD", bd("4000")),
            PositionExposureValue("XYZ", "listing-xetr", "EUR", bd("3000"))
        )
    )

    private fun snapshot(at: Long, equity: String, flows: String) = PortfolioValuationSnapshot(
        portfolioId = "p1", valuationDateUtc = "d$at", valuationAtEpochMillis = at, capturedAtEpochMillis = at,
        baseCurrency = "EUR", totalEquityBase = bd(equity), marketValueBase = bd("0"), cashValueBase = bd(equity),
        externalFlowsBase = bd(flows), fxSelectionPolicyVersion = "fx-1", provenanceDigest = "x", maxDataAgeMillis = day
    )

    private fun inputs(
        side: ProposedOrderSide = ProposedOrderSide.BUY,
        price: String = "100.1",
        history: List<PortfolioValuationSnapshot> = listOf(
            snapshot(8 * day + 23 * hour, equity = "19000", flows = "14000"),
            snapshot(9 * day + 23 * hour, equity = "20000", flows = "14000")
        ),
        current: PortfolioPerformanceSnapshot = valuation,
        assetClasses: Map<String, AssetClass> = mapOf("ABC" to AssetClass.EQUITY, "XYZ" to AssetClass.FUND),
        quote: PreTradeQuote = PreTradeQuote(bd("99.9"), bd("100.1"), evaluatedAt - 20 * 60_000L, "EODHD")
    ) = PreTradeStateInputs(
        portfolioId = "p1",
        order = PreTradeOrderInput(
            proposalId = "proposal-1", instrumentId = "ABC", listingId = "listing-xnas", side = side,
            quantity = bd("10"), price = bd(price), currency = "USD", fxRateToBaseCurrency = bd("0.9")
        ),
        costs = PaperExecutionPolicy(
            maxQuoteAgeMillis = 20 * 60_000L, slippageBps = bd("10"), fixedFee = bd("1"),
            proportionalFeeRate = bd("0.001")
        ),
        valuation = current,
        holdings = PreTradeAccountHoldings(cashInOrderCurrency = bd("2000"), instrumentQuantity = bd("40")),
        assetClasses = assetClasses,
        history = history,
        quote = quote,
        averageDailyTradedValue = TradedValue(bd("5000000"), 9 * day),
        duplicateOpenOrderExists = false,
        ordersInWindow = 2,
        killSwitchActive = false,
        marketOpen = true,
        evaluatedAtEpochMillis = evaluatedAt
    )

    @Test fun aBuyIsValuedInBaseCurrencyWithConservativeCostsAndTheAdverseMoveLoss() {
        val order = PreTradeStateBuilder.build(inputs()).proposal

        // 10 × 100.1 USD = 1 001 USD × 0.9 = 900.90 EUR.
        assertAmount("900.90", order.orderValueBaseCurrency)
        // (1 fixed + 1.001 fee + 1.001 slippage) USD × 0.9 = 2.7018 → rounded up to 2.71 EUR.
        assertAmount("2.71", order.estimatedCostsBaseCurrency)
        // 900.90 × 10 % adverse move + 2.71 costs.
        assertAmount("92.80", order.estimatedLossBaseCurrency)
        assertEquals(ProposedOrderSide.BUY, order.side)
        assertEquals("listing-xnas", order.listingId)
        assertAmount("0.9", order.fxRateToBaseCurrency)
    }

    @Test fun aSellCountsOnlyItsCostsAndReducesTheProjectedExposure() {
        val built = PreTradeStateBuilder.build(inputs(side = ProposedOrderSide.SELL, price = "99.9"))

        val proposal = built.proposal
        assertAmount(proposal.estimatedCostsBaseCurrency.toPlainString(), proposal.estimatedLossBaseCurrency)
        // 4 000 − 10 × 99.9 × 0.9 (899.10).
        assertAmount("3100.90", built.state.projectedInstrumentExposureBaseCurrency)
        assertAmount("6100.90", built.state.projectedPortfolioExposureBaseCurrency)
    }

    @Test fun projectsExposureByInstrumentPortfolioQuoteCurrencyAndEveryAssetClass() {
        val state = PreTradeStateBuilder.build(inputs()).state

        assertAmount("4900.90", state.projectedInstrumentExposureBaseCurrency)
        assertAmount("7900.90", state.projectedPortfolioExposureBaseCurrency)
        assertAmount("4900.90", state.projectedExposureByQuoteCurrencyBaseCurrency?.get("USD"))
        assertAmount("3000", state.projectedExposureByQuoteCurrencyBaseCurrency?.get("EUR"))
        val byClass = requireNotNull(state.projectedExposureByAssetClassBaseCurrency)
        assertEquals(AssetClass.entries.toSet(), byClass.keys)
        assertAmount("4900.90", byClass[AssetClass.EQUITY])
        assertAmount("3000", byClass[AssetClass.FUND])
        assertAmount("0", byClass[AssetClass.COMMODITY])
        assertAmount("20000", state.equityBaseCurrency)
        assertAmount("1800", state.availableCashBaseCurrency)
        assertAmount("40", state.availableInstrumentQuantity)
    }

    @Test fun anUnclassifiedHoldingLeavesTheAssetClassBreakdownMissing() {
        val state = PreTradeStateBuilder.build(inputs(assetClasses = mapOf("ABC" to AssetClass.EQUITY))).state
        assertNull(state.projectedExposureByAssetClassBaseCurrency)
    }

    @Test fun dailyLossAndDrawdownComeFromTheSnapshotsWithoutCountingExternalFlowsAsReturns() {
        val history = listOf(
            snapshot(8 * day + 23 * hour, equity = "20000", flows = "10000"),
            // A 4 000 deposit: the index only grows 5 %, to 1.05.
            snapshot(9 * day + 23 * hour, equity = "25000", flows = "14000")
        )
        // Today another 1 000 is deposited and equity is 21 000: 25 000 + 1 000 − 21 000 = 5 000 lost today.
        val current = valuation.copy(totalEquityBase = bd("21000"), externalFlowsBase = bd("15000"))

        val state = PreTradeStateBuilder.build(inputs(history = history, current = current)).state

        assertAmount("5000", state.dailyLossBaseCurrency)
        // Index today: 1.05 × (21 000 − 1 000) / 25 000 = 0.84 → drawdown 1 − 0.84 / 1.05 = 0.20.
        assertAmount("0.2", state.drawdownFraction.setScale(10, java.math.RoundingMode.HALF_UP))
    }

    @Test fun withoutASnapshotBeforeTodayThereIsNoDailyReferenceAndNothingIsBuilt() {
        val onlyToday = listOf(snapshot(10 * day + hour, equity = "20000", flows = "14000"))
        val failure = assertThrows(PreTradeInputsUnavailable::class.java) {
            PreTradeStateBuilder.build(inputs(history = onlyToday))
        }
        assertEquals(PreTradeRejectionReason.RISK_HISTORY_MISSING, failure.reason)
    }

    @Test fun theQuoteGivesTheMidPriceTheSpreadAndQualityAsOfItsOldestInput() {
        val built = PreTradeStateBuilder.build(inputs())

        assertAmount("100", built.state.latestMarketPrice)
        assertEquals("listing-xnas", built.state.latestMarketPriceListingId)
        assertEquals("USD", built.state.latestMarketPriceCurrency)
        assertEquals(9 * day, built.state.valuationAsOfEpochMillis)
        assertAmount("20", built.marketQuality.spreadBps)
        assertAmount("5000000", built.marketQuality.averageDailyTradedValueBaseCurrency)
        assertEquals(9 * day, built.marketQuality.observedAtEpochMillis)
        assertEquals("EODHD", built.marketQuality.sourceId)

        val crossed = PreTradeQuote(bd("101"), bd("100"), evaluatedAt, "EODHD")
        assertNull(PreTradeStateBuilder.build(inputs(quote = crossed)).marketQuality.spreadBps)
    }

    @Test fun builtInputsPassTheEvaluatorUnderTheShippedPolicyWhenEverythingIsInOrder() {
        val built = PreTradeStateBuilder.build(inputs())
        val profile = RiskProfile(
            profileId = "portfolio-p1", version = 1, status = RiskProfileStatus.ACTIVE, portfolioId = "p1",
            strategyId = null, baseCurrency = "EUR", maxRiskPerTradePct = bd("0.02"), maxOrderExposurePct = bd("0.25"),
            maxInstrumentExposurePct = bd("0.30"), maxPortfolioExposurePct = bd("1"), maxDailyLossPct = bd("0.05"),
            maxDrawdownPct = bd("0.30"), maxDataAgeMillis = 4 * day, maxPriceDeviationBps = bd("100"),
            maxOrdersPerWindow = 10, orderWindowMillis = day, profitTargetPct = null, profitTargetNetOfCosts = true
        )
        val decision = PreTradeRiskEvaluator.evaluate(
            PreTradeEvaluationRequest(
                origin = ProposalOrigin.MANUAL, signal = null,
                riskSnapshot = AportIqRiskPolicy.snapshot(profile, evaluatedAt),
                proposal = built.proposal, portfolioState = built.state, evaluatedAtEpochMillis = evaluatedAt,
                marketQuality = built.marketQuality,
                instrumentClassification = VerifiedAssetClassification(
                    "ABC", AssetClass.EQUITY, ASSET_CLASS_TAXONOMY_VERSION, "reference", verifiedAtEpochMillis = day
                )
            )
        )
        assertTrue("rejected for ${decision.reasons}", decision.reasons.isEmpty())
    }
}
