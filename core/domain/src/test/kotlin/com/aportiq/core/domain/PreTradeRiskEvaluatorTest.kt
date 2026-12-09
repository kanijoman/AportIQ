package com.aportiq.core.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreTradeRiskEvaluatorTest : PreTradeEvaluatorFixture() {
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
}
