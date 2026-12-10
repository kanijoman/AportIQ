package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.*
import org.junit.Test

class PortfolioPerformanceCalculatorTest {
    private fun d(value: String) = BigDecimal(value)

    private fun event(
        type: LedgerType,
        amount: String,
        at: Long,
        id: String,
        instrument: String? = null,
        quantity: String = "0",
        price: String = "0",
        fee: String = "0"
    ) = LedgerEvent(
        type = type,
        currency = "EUR",
        cashAmount = d(amount),
        instrumentId = instrument,
        quantity = d(quantity),
        unitPrice = d(price),
        fee = d(fee),
        occurredAtEpochMillis = at,
        id = id,
        brokerAccountId = "manual",
        accountAttribution = AccountAttribution.ACCOUNT
    )

    private fun calculate(
        events: List<LedgerEvent>,
        prices: List<MarketPriceObservation> = emptyList(),
        fx: List<FxObservation> = emptyList(),
        base: String = "EUR",
        at: Long = 10,
        maxAge: Long = 10,
        fxSelectionPolicy: FxRateSelectionPolicy = FxRateSelectionPolicy.DEFAULT
    ) = PortfolioPerformanceCalculator.calculate(
        events, prices, fx, base, at, maxAge, fxSelectionPolicy
    )

    @Test
    fun separatesExternalFlowsFromRealizedAndUnrealizedInvestmentPnlAndIncludesFees() {
        val snapshot = calculate(
            events = listOf(
                event(LedgerType.DEPOSIT, "1000", 1, "deposit"),
                event(LedgerType.BUY, "-505", 2, "buy", "ABC", "5", "100", "5"),
                event(LedgerType.SELL, "238", 3, "sell", "ABC", "2", "120", "2")
            ),
            prices = listOf(MarketPriceObservation("ABC", "EUR", d("130"), 10, "test-feed"))
        )

        assertEquals(0, snapshot.cashValueBase.compareTo(d("733")))
        assertEquals(0, snapshot.marketValueBase.compareTo(d("390")))
        assertEquals(0, snapshot.totalEquityBase.compareTo(d("1123")))
        assertEquals(0, snapshot.openCostBasisBase.compareTo(d("303")))
        assertEquals(0, snapshot.realizedPnlBase.compareTo(d("36")))
        assertEquals(0, snapshot.unrealizedPnlBase.compareTo(d("87")))
        assertEquals(0, snapshot.feesBase.compareTo(d("7")))
        assertEquals(0, snapshot.externalFlowsBase.compareTo(d("1000")))
    }

    @Test
    fun realizesProfitAgainstTheSellingAccountsOwnAverageCost() {
        val events = listOf(
            event(LedgerType.DEPOSIT, "100", 1, "deposit-a").copy(brokerAccountId = "account-a"),
            event(LedgerType.DEPOSIT, "200", 1, "deposit-b").copy(brokerAccountId = "account-b"),
            event(LedgerType.BUY, "-10", 2, "buy-a", "ABC", "1", "10").copy(brokerAccountId = "account-a"),
            event(LedgerType.BUY, "-100", 3, "buy-b", "ABC", "1", "100").copy(brokerAccountId = "account-b"),
            event(LedgerType.SELL, "110", 4, "sell-b", "ABC", "1", "110").copy(brokerAccountId = "account-b")
        )
        val snapshot = calculate(
            events,
            prices = listOf(MarketPriceObservation("ABC", "EUR", d("10"), 10, "feed"))
        )

        assertEquals(0, snapshot.realizedPnlBase.compareTo(d("10")))
        assertEquals(0, snapshot.unrealizedPnlBase.compareTo(BigDecimal.ZERO))
        assertEquals(0, snapshot.openCostBasisBase.compareTo(d("10")))
    }

    @Test
    fun calculatesPnlForLegacyUnattributedHistoricalTrades() {
        val legacy = AccountAttribution.LEGACY_UNATTRIBUTED
        val events = listOf(
            event(LedgerType.DEPOSIT, "100", 1, "legacy-deposit")
                .copy(brokerAccountId = null, accountAttribution = legacy),
            event(LedgerType.BUY, "-52", 2, "legacy-buy", "ABC", "2", "25", "2")
                .copy(brokerAccountId = null, accountAttribution = legacy),
            event(LedgerType.SELL, "28", 3, "legacy-sell", "ABC", "1", "30", "2")
                .copy(brokerAccountId = null, accountAttribution = legacy)
        )
        val snapshot = calculate(
            events,
            prices = listOf(MarketPriceObservation("ABC", "EUR", d("30"), 10, "feed"))
        )

        assertEquals(0, snapshot.realizedPnlBase.compareTo(d("2")))
        assertEquals(0, snapshot.unrealizedPnlBase.compareTo(d("4")))
        assertEquals(0, snapshot.externalFlowsBase.compareTo(d("100")))
    }

    @Test
    fun externalDepositIsNotReportedAsInvestmentProfit() {
        val snapshot = calculate(listOf(event(LedgerType.DEPOSIT, "500", 1, "deposit"),
                event(LedgerType.WITHDRAWAL, "-50", 2, "withdrawal")))
        assertEquals(0, snapshot.totalEquityBase.compareTo(d("450")))
        assertEquals(0, snapshot.externalFlowsBase.compareTo(d("450")))
        assertEquals(0, snapshot.realizedPnlBase.compareTo(BigDecimal.ZERO))
        assertEquals(0, snapshot.unrealizedPnlBase.compareTo(BigDecimal.ZERO))
    }

    @Test
    fun usesHistoricalFxForExternalFlowsAndSalePnlAndCurrentFxForCashAndValuation() {
        val events = listOf(
            event(LedgerType.DEPOSIT, "100", 2, "deposit").copy(currency = "USD"),
            event(LedgerType.BUY, "-50", 3, "buy", "US-ABC", "1", "50").copy(currency = "USD"),
            event(LedgerType.SELL, "60", 4, "sell", "US-ABC", "1", "60").copy(currency = "USD")
        )
        val snapshot = calculate(
            events = events,
            base = "EUR",
            at = 10,
            prices = emptyList(),
            fx = listOf(
                FxObservation("USD", "EUR", d("0.8"), 2, "fx-at-deposit", receivedAtEpochMillis = 2),
                FxObservation("USD", "EUR", d("0.85"), 3, "fx-at-buy", receivedAtEpochMillis = 3),
                FxObservation("USD", "EUR", d("0.9"), 4, "fx-at-sale", receivedAtEpochMillis = 4),
                FxObservation("USD", "EUR", d("0.95"), 10, "fx-at-valuation", receivedAtEpochMillis = 10)
            )
        )

        assertEquals(0, snapshot.cashValueBase.compareTo(d("104.5")))
        assertEquals(0, snapshot.marketValueBase.compareTo(BigDecimal.ZERO))
        assertEquals(0, snapshot.realizedPnlBase.compareTo(d("11.5")))
        assertEquals(0, snapshot.externalFlowsBase.compareTo(d("80")))
        assertEquals(0, snapshot.totalPnlBase.compareTo(d("24.5")))
        assertEquals(0, snapshot.cashAndFxContributionBase.compareTo(d("13")))
        assertEquals(0, snapshot.fxDataUsed.map { it.source }.toSet().size.compareTo(4))
    }

    @Test
    fun ignoresEventsAfterValuationTimestamp() {
        val snapshot = calculate(
            events = listOf(
                event(LedgerType.DEPOSIT, "100", 1, "deposit"),
                event(LedgerType.WITHDRAWAL, "-50", 11, "future-withdrawal")
            )
        )
        assertEquals(0, snapshot.cashValueBase.compareTo(d("100")))
        assertEquals(0, snapshot.externalFlowsBase.compareTo(d("100")))
    }

    @Test
    fun excludesOrdinaryReversalAndOriginalFromPerformance() {
        val buy = event(LedgerType.BUY, "-102", 2, "buy", "ABC", "2", "50", "2")
        val reversal = buy.copy(id = "buy-reversal", occurredAtEpochMillis = 3, reversesEventId = "buy")
        val snapshot = calculate(
            events = listOf(event(LedgerType.DEPOSIT, "200", 1, "deposit"), buy, reversal)
        )
        assertEquals(0, snapshot.cashValueBase.compareTo(d("200")))
        assertEquals(0, snapshot.feesBase.compareTo(BigDecimal.ZERO))
        assertEquals(0, snapshot.openCostBasisBase.compareTo(BigDecimal.ZERO))
    }

    @Test
    fun supportsInverseFxQuoteAndRejectsStaleFx() {
        val events = listOf(event(LedgerType.DEPOSIT, "10", 1, "deposit").copy(currency = "USD"))
        val inverseAtEvent = FxObservation("EUR", "USD", d("1.25"), 1, "inverse-at-event", receivedAtEpochMillis = 1)
        val inverseAtValuation = FxObservation("EUR", "USD", d("1.25"), 10, "inverse-at-valuation", receivedAtEpochMillis = 10)
        val snapshot = calculate(
            events,
            base = "EUR",
            fx = listOf(inverseAtEvent, inverseAtValuation)
        )
        assertEquals(0, snapshot.cashValueBase.compareTo(d("8")))
        assertEquals(2, snapshot.fxDataUsed.size)

        try {
            calculate(events, base = "EUR", fx = listOf(inverseAtEvent), at = 10, maxAge = 5)
            fail("Expected stale inverse FX observation rejection")
        } catch (_: LedgerException) {
            // Expected.
        }
    }

    @Test
    fun rejectsMissingFxAndDoesNotTriangulate() {
        val events = listOf(event(LedgerType.DEPOSIT, "10", 1, "deposit").copy(currency = "USD"))
        val fx = listOf(FxObservation("USD", "GBP", d("0.8"), 1, "feed", receivedAtEpochMillis = 1))
        try {
            calculate(events, base = "EUR", fx = fx)
            fail("Expected missing direct/inverse FX rate")
        } catch (_: LedgerException) {
            // Expected.
        }
    }

    @Test
    fun rejectsStaleOrFutureMarketDataAndNonRawPriceBasis() {
        val events = listOf(
            event(LedgerType.DEPOSIT, "100", 1, "deposit"),
            event(LedgerType.BUY, "-10", 2, "buy", "ABC", "1", "10")
        )
        val stale = MarketPriceObservation("ABC", "EUR", d("12"), 0, "feed")
        try {
            calculate(events, prices = listOf(stale), at = 10, maxAge = 5)
            fail("Expected stale market data rejection")
        } catch (_: LedgerException) {
            // Expected.
        }

        val future = stale.copy(observedAtEpochMillis = 11)
        try {
            calculate(events, prices = listOf(future), at = 10)
            fail("Future market prices must not be used")
        } catch (_: LedgerException) {
            // Expected.
        }

        val adjusted = stale.copy(observedAtEpochMillis = 10, basis = MarketPriceBasis.TOTAL_RETURN_ADJUSTED)
        try {
            calculate(events, prices = listOf(adjusted))
            fail("Expected RAW price basis rejection")
        } catch (_: LedgerException) {
            // Expected.
        }
    }

    private fun oneAbcHeld() =
        listOf(event(LedgerType.DEPOSIT, "100", 1, "deposit"), event(LedgerType.BUY, "-10", 2, "buy", "ABC", "1", "10"))

    /** #215: a RAW and an adjusted price of the same session made the whole valuation fail as a "duplicate". */
    @Test
    fun rawAndAdjustedPricesOfTheSameSessionValueWithTheRawOneRegression() {
        val events = oneAbcHeld()
        val raw = MarketPriceObservation("ABC", "EUR", d("12"), 9, "feed")
        val adjusted = raw.copy(price = d("11.5"), basis = MarketPriceBasis.SPLIT_ADJUSTED)

        assertEquals(0, calculate(events, prices = listOf(raw, adjusted)).marketValueBase.compareTo(d("12")))
    }

    @Test
    fun latestRevisionReceivedByTheValuationTimeWinsForTheSameSession() {
        val events = oneAbcHeld()
        val first = MarketPriceObservation("ABC", "EUR", d("12"), 8, "feed", receivedAtEpochMillis = 8)
        val corrected = first.copy(price = d("12.5"), receivedAtEpochMillis = 9)
        val tooLate = first.copy(price = d("99"), receivedAtEpochMillis = 11)

        val snapshot = calculate(events, prices = listOf(first, corrected, tooLate), at = 10)
        assertEquals(0, snapshot.marketValueBase.compareTo(d("12.5")))
    }

    @Test
    fun newerAdjustedPriceDoesNotHideTheLatestRawPrice() {
        val events = oneAbcHeld()
        val raw = MarketPriceObservation("ABC", "EUR", d("12"), 9, "feed")
        val newerAdjusted =
            raw.copy(price = d("11"), observedAtEpochMillis = 10, basis = MarketPriceBasis.TOTAL_RETURN_ADJUSTED)

        assertEquals(0, calculate(events, prices = listOf(raw, newerAdjusted)).marketValueBase.compareTo(d("12")))
    }

    @Test
    fun conflictingRawPricesWithIdenticalTimestampsStillFailClosed() {
        val events = oneAbcHeld()
        val a = MarketPriceObservation("ABC", "EUR", d("12"), 9, "feed-a")
        val b = a.copy(price = d("13"), source = "feed-b")
        assertThrows(IllegalArgumentException::class.java) { calculate(events, prices = listOf(a, b)) }
    }

    @Test
    fun historicalFxReceivedAfterTheEventButBeforeTheValuationStillPricesTheOperationRegression() {
        val events = listOf(event(LedgerType.DEPOSIT, "100", 2, "deposit").copy(currency = "USD"))
        val lateBackfill = FxObservation("USD", "EUR", d("0.8"), 1, "backfill", receivedAtEpochMillis = 8)
        val atValuation = FxObservation("USD", "EUR", d("0.9"), 10, "fresh", receivedAtEpochMillis = 10)

        val snapshot = calculate(events, fx = listOf(lateBackfill, atValuation), base = "EUR", at = 10)

        assertEquals(0, snapshot.externalFlowsBase.compareTo(d("80")))
        assertEquals(0, snapshot.cashValueBase.compareTo(d("90")))
    }

    @Test
    fun aBackfilledRateNeverReplacesOneAlreadyKnownAtTheEventRegression() {
        val events = listOf(event(LedgerType.DEPOSIT, "100", 2, "deposit").copy(currency = "USD"))
        val knownAtEvent = FxObservation("USD", "EUR", d("0.8"), 1, "live", receivedAtEpochMillis = 1)
        val revisedLater = FxObservation("USD", "EUR", d("0.9"), 2, "revision", receivedAtEpochMillis = 8)
        val atValuation = FxObservation("USD", "EUR", d("0.95"), 10, "fresh", receivedAtEpochMillis = 10)

        val snapshot = calculate(events, fx = listOf(knownAtEvent, revisedLater, atValuation), base = "EUR", at = 10)

        assertEquals(0, snapshot.externalFlowsBase.compareTo(d("80")))
    }

    @Test
    fun historicalFxMustStillBeObservedByTheEventAndKnownByTheValuation() {
        val events = listOf(event(LedgerType.DEPOSIT, "100", 2, "deposit").copy(currency = "USD"))
        val observedAfterEvent = FxObservation("USD", "EUR", d("0.8"), 5, "late", receivedAtEpochMillis = 5)
        val receivedAfterValuation = FxObservation("USD", "EUR", d("0.8"), 1, "later", receivedAtEpochMillis = 11)
        val atValuation = FxObservation("USD", "EUR", d("0.9"), 10, "fresh", receivedAtEpochMillis = 10)

        listOf(observedAfterEvent, receivedAfterValuation).forEach { unusable ->
            val error = assertThrows(LedgerException::class.java) {
                calculate(events, fx = listOf(unusable, atValuation), base = "EUR", at = 10)
            }
            assertEquals("Missing fresh FX observation for USD/EUR at 2", error.message)
        }
    }

    @Test
    fun ignoresFutureFxObservations() {
        val events = listOf(event(LedgerType.DEPOSIT, "10", 1, "deposit").copy(currency = "USD"))
        val futureFx = FxObservation("USD", "EUR", d("0.9"), 11, "future-feed", receivedAtEpochMillis = 11)
        try {
            calculate(events, fx = listOf(futureFx), base = "EUR", at = 10)
            fail("Future FX observations must not be used")
        } catch (_: LedgerException) {
            // Expected.
        }
    }

    @Test
    fun rejectsDuplicateFxObservationAndInvalidSource() {
        val events = listOf(event(LedgerType.DEPOSIT, "10", 1, "deposit").copy(currency = "USD"))
        val duplicate = FxObservation("USD", "EUR", d("0.9"), 1, "feed", receivedAtEpochMillis = 1)
        try {
            calculate(events, fx = listOf(duplicate, duplicate))
            fail("Expected duplicate FX observation rejection")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        try {
            calculate(events, fx = listOf(duplicate.copy(source = " ")))
            fail("Expected missing source rejection")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    @Test
    fun ignoresFxReceivedAfterTheValuationInstantEvenWhenItsMarketTimestampIsHistorical() {
        val events = listOf(event(LedgerType.DEPOSIT, "10", 1, "deposit").copy(currency = "USD"))
        val notYetReceived = FxObservation(
            baseCurrency = "USD",
            quoteCurrency = "EUR",
            rate = d("0.9"),
            observedAtEpochMillis = 2,
            source = "ecb",
            receivedAtEpochMillis = 11
        )
        try {
            calculate(events, fx = listOf(notYetReceived), base = "EUR", at = 10)
            fail("An FX observation received after valuation time must not be used")
        } catch (_: LedgerException) {
            // Expected: historical event time does not imply historical availability.
        }
    }

    @Test
    fun rejectsMarketPriceReceivedAfterTheValuationInstant() {
        val events = listOf(
            event(LedgerType.DEPOSIT, "200", 1, "deposit"),
            event(LedgerType.BUY, "-100", 2, "buy", "ABC", "1", "100")
        )
        try {
            calculate(
                events,
                prices = listOf(
                    MarketPriceObservation(
                        instrumentId = "ABC",
                        currency = "EUR",
                        price = d("100"),
                        observedAtEpochMillis = 10,
                        source = "late-feed",
                        receivedAtEpochMillis = 11
                    )
                ),
                at = 10
            )
            fail("A market price not yet received at valuation time must not be used")
        } catch (_: LedgerException) {
            // Expected: no point-in-time price was available.
        }
    }

    @Test
    fun acceptsMarketPriceReceivedExactlyAtTheValuationInstant() {
        val events = listOf(
            event(LedgerType.DEPOSIT, "200", 1, "deposit"),
            event(LedgerType.BUY, "-100", 2, "buy", "ABC", "1", "100")
        )
        val snapshot = calculate(
            events,
            prices = listOf(
                MarketPriceObservation(
                    instrumentId = "ABC",
                    currency = "EUR",
                    price = d("100"),
                    observedAtEpochMillis = 10,
                    source = "on-time-feed",
                    receivedAtEpochMillis = 10
                )
            ),
            at = 10
        )
        assertEquals(0, snapshot.marketValueBase.compareTo(d("100")))
    }


    @Test
    fun acceptsDifferentFxRateTypesAndSelectsTheConfiguredValuationType() {
        val events = listOf(event(LedgerType.DEPOSIT, "100", 10, "deposit").copy(currency = "USD"))
        val reference = FxObservation("USD", "EUR", d("0.90"), 10, "ecb", FxRateType.REFERENCE, receivedAtEpochMillis = 10)
        val mid = FxObservation("USD", "EUR", d("0.91"), 10, "market-feed", FxRateType.MID, receivedAtEpochMillis = 10)

        val first = calculate(events, fx = listOf(mid, reference), base = "EUR")
        val reversed = calculate(events, fx = listOf(reference, mid), base = "EUR")

        assertEquals(0, first.cashValueBase.compareTo(d("90")))
        assertEquals(0, reversed.cashValueBase.compareTo(d("90")))
        assertEquals(FxRateType.REFERENCE, first.fxDataUsed.single().rateType)
    }

    @Test
    fun selectsConfiguredSourcePriorityForSamePairTimeAndRateType() {
        val events = listOf(event(LedgerType.DEPOSIT, "100", 10, "deposit").copy(currency = "USD"))
        val observations = listOf(
            FxObservation("USD", "EUR", d("0.92"), 10, "secondary", FxRateType.REFERENCE, receivedAtEpochMillis = 10),
            FxObservation("USD", "EUR", d("0.90"), 10, "primary", FxRateType.REFERENCE, receivedAtEpochMillis = 10)
        )
        val policy = FxRateSelectionPolicy(
            version = "test-policy-v1",
            valuationRateTypePriority = listOf(FxRateType.REFERENCE, FxRateType.MID),
            transactionRateTypePriority = listOf(FxRateType.EXECUTION, FxRateType.REFERENCE, FxRateType.MID),
            sourcePriority = listOf("primary", "secondary")
        )

        val first = calculate(events, fx = observations, base = "EUR", fxSelectionPolicy = policy)
        val reversed = calculate(events, fx = observations.reversed(), base = "EUR", fxSelectionPolicy = policy)

        assertEquals(0, first.cashValueBase.compareTo(d("90")))
        assertEquals(0, reversed.cashValueBase.compareTo(d("90")))
        assertEquals("primary", first.fxDataUsed.single().source)
        assertEquals("test-policy-v1", first.fxSelectionPolicyVersion)
    }

    @Test
    fun transactionConversionsPreferExecutionWhileValuationUsesReferenceRates() {
        val events = listOf(
            event(LedgerType.DEPOSIT, "100", 2, "deposit").copy(currency = "USD")
        )
        val fx = listOf(
            FxObservation("USD", "EUR", d("0.80"), 2, "reference-at-event", FxRateType.REFERENCE, receivedAtEpochMillis = 2),
            FxObservation("USD", "EUR", d("0.75"), 2, "execution-at-event", FxRateType.EXECUTION, receivedAtEpochMillis = 2),
            FxObservation("USD", "EUR", d("0.90"), 10, "reference-at-valuation", FxRateType.REFERENCE, receivedAtEpochMillis = 10),
            FxObservation("USD", "EUR", d("0.95"), 10, "execution-at-valuation", FxRateType.EXECUTION, receivedAtEpochMillis = 10)
        )

        val snapshot = calculate(events, fx = fx, base = "EUR")

        assertEquals(0, snapshot.externalFlowsBase.compareTo(d("75")))
        assertEquals(0, snapshot.cashValueBase.compareTo(d("90")))
        assertEquals(
            setOf("execution-at-event", "reference-at-valuation"),
            snapshot.fxDataUsed.map { it.source }.toSet()
        )
    }

    @Test
    fun valuationPolicyFailsClosedWhenOnlyBidAskOrExecutionRatesExist() {
        val events = listOf(event(LedgerType.DEPOSIT, "100", 10, "deposit").copy(currency = "USD"))
        val fx = listOf(
            FxObservation("USD", "EUR", d("0.89"), 10, "bid-feed", FxRateType.BID, receivedAtEpochMillis = 10),
            FxObservation("USD", "EUR", d("0.91"), 10, "ask-feed", FxRateType.ASK, receivedAtEpochMillis = 10),
            FxObservation("USD", "EUR", d("0.90"), 10, "execution-feed", FxRateType.EXECUTION, receivedAtEpochMillis = 10)
        )

        try {
            calculate(events, fx = fx, base = "EUR")
            fail("Valuation must not silently use BID, ASK or EXECUTION rates")
        } catch (_: LedgerException) {
            // Expected: the valuation policy accepts REFERENCE or MID only.
        }
    }

    @Test
    fun acceptsSamePairAndObservationTimeAcrossSourcesAndTypesButRejectsSameIdentity() {
        val events = listOf(event(LedgerType.DEPOSIT, "100", 10, "deposit").copy(currency = "USD"))
        val reference = FxObservation("USD", "EUR", d("0.90"), 10, "ecb", FxRateType.REFERENCE, receivedAtEpochMillis = 10)
        val mid = FxObservation("USD", "EUR", d("0.91"), 10, "market-feed", FxRateType.MID, receivedAtEpochMillis = 10)

        val snapshot = calculate(events, fx = listOf(reference, mid), base = "EUR")
        assertEquals(FxRateType.REFERENCE, snapshot.fxDataUsed.single().rateType)

        try {
            calculate(events, fx = listOf(reference, reference.copy(rate = d("0.89"))), base = "EUR")
            fail("Conflicting payloads with the same observation identity must be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected: identity includes pair, observedAt, receivedAt, source and rate type.
        }
    }


    @Test
    fun usesLatestReceivedRevisionOnlyAfterItsReceiptTime() {
        val events = listOf(event(LedgerType.DEPOSIT, "100", 10, "deposit").copy(currency = "USD"))
        val firstRevision = FxObservation(
            "USD", "EUR", d("0.90"), 10, "ecb", FxRateType.REFERENCE, receivedAtEpochMillis = 10
        )
        val revised = firstRevision.copy(rate = d("0.95"), receivedAtEpochMillis = 11)

        val atOriginalReceipt = calculate(events, fx = listOf(firstRevision, revised), base = "EUR", at = 10)
        val afterRevisionReceipt = calculate(events, fx = listOf(revised, firstRevision), base = "EUR", at = 12)

        assertEquals(0, atOriginalReceipt.cashValueBase.compareTo(d("90")))
        assertEquals(0, afterRevisionReceipt.cashValueBase.compareTo(d("95")))
        assertEquals(10L, atOriginalReceipt.fxDataUsed.single().receivedAtEpochMillis)
        assertTrue(afterRevisionReceipt.fxDataUsed.any { it.receivedAtEpochMillis == 11L })
    }

    @Test
    fun freshestEligibleObservationWinsBeforeRateTypePriority() {
        val events = listOf(event(LedgerType.DEPOSIT, "100", 10, "deposit").copy(currency = "USD"))
        val fx = listOf(
            FxObservation("USD", "EUR", d("0.90"), 9, "ecb", FxRateType.REFERENCE, receivedAtEpochMillis = 9),
            FxObservation("USD", "EUR", d("0.92"), 10, "market-feed", FxRateType.MID, receivedAtEpochMillis = 10)
        )

        val snapshot = calculate(events, fx = fx, base = "EUR")

        assertEquals(0, snapshot.cashValueBase.compareTo(d("92")))
        assertEquals(FxRateType.MID, snapshot.fxDataUsed.single().rateType)
    }



    @Test
    fun valuesTheSameInstrumentIndependentlyAcrossTwoListings() {
        val events = listOf(
            event(LedgerType.DEPOSIT, "500", 1, "deposit"),
            event(LedgerType.BUY, "-100", 2, "buy-xnas", "ABC", "1", "100")
                .copy(listingId = "listing-xnas"),
            event(LedgerType.BUY, "-200", 3, "buy-xetr", "ABC", "1", "200")
                .copy(listingId = "listing-xetr")
        )
        val prices = listOf(
            MarketPriceObservation("ABC", "EUR", d("110"), 10, "feed-xnas", listingId = "listing-xnas"),
            MarketPriceObservation("ABC", "EUR", d("220"), 10, "feed-xetr", listingId = "listing-xetr")
        )

        val snapshot = calculate(events, prices = prices)

        assertEquals(0, snapshot.marketValueBase.compareTo(d("330")))
        assertEquals(0, snapshot.openCostBasisBase.compareTo(d("300")))
        assertEquals(0, snapshot.unrealizedPnlBase.compareTo(d("30")))
        assertEquals(2, snapshot.marketDataUsed.size)
        assertEquals(setOf("listing-xnas", "listing-xetr"), snapshot.marketDataUsed.map { it.listingId }.toSet())
    }

    @Test
    fun realizesAndRetainsCostBasisWithinTheSoldListingOnly() {
        val events = listOf(
            event(LedgerType.DEPOSIT, "600", 1, "deposit"),
            event(LedgerType.BUY, "-200", 2, "buy-xnas", "ABC", "2", "100")
                .copy(listingId = "listing-xnas"),
            event(LedgerType.BUY, "-200", 3, "buy-xetr", "ABC", "1", "200")
                .copy(listingId = "listing-xetr"),
            event(LedgerType.SELL, "120", 4, "sell-xnas", "ABC", "1", "120")
                .copy(listingId = "listing-xnas")
        )
        val prices = listOf(
            MarketPriceObservation("ABC", "EUR", d("100"), 10, "feed-xnas", listingId = "listing-xnas"),
            MarketPriceObservation("ABC", "EUR", d("200"), 10, "feed-xetr", listingId = "listing-xetr")
        )

        val snapshot = calculate(events, prices = prices)

        assertEquals(0, snapshot.realizedPnlBase.compareTo(d("20")))
        assertEquals(0, snapshot.openCostBasisBase.compareTo(d("300")))
        assertEquals(0, snapshot.marketValueBase.compareTo(d("300")))
        assertEquals(0, snapshot.unrealizedPnlBase.compareTo(BigDecimal.ZERO))
    }

    @Test
    fun doesNotUseAnotherListingsPriceWhenHeldListingHasNoEligiblePrice() {
        val events = listOf(
            event(LedgerType.DEPOSIT, "200", 1, "deposit"),
            event(LedgerType.BUY, "-100", 2, "buy", "ABC", "1", "100")
                .copy(listingId = "listing-xnas")
        )
        val otherListingPrice = MarketPriceObservation(
            "ABC", "EUR", d("150"), 10, "feed-xetr", listingId = "listing-xetr"
        )

        try {
            calculate(events, prices = listOf(otherListingPrice))
            fail("A different listing price must not value the held listing")
        } catch (_: LedgerException) {
            // Expected: listing identity is part of the price selection key.
        }
    }

    @Test
    fun doesNotUseListingPriceForLegacyPositionWithoutVerifiedListing() {
        val events = listOf(
            event(LedgerType.DEPOSIT, "200", 1, "deposit"),
            event(LedgerType.BUY, "-100", 2, "buy", "ABC", "1", "100")
        )
        val attributedPrice = MarketPriceObservation(
            "ABC", "EUR", d("150"), 10, "feed-xnas", listingId = "listing-xnas"
        )

        try {
            calculate(events, prices = listOf(attributedPrice))
            fail("A listing-specific price must not be assigned to an unattributed legacy position")
        } catch (_: LedgerException) {
            // Expected: legacy null listing can only use legacy null-listing prices.
        }
    }


    @Test
    fun returnsPerPositionBaseCurrencyExposureWithListingIdentity() {
        val events = listOf(
            event(LedgerType.DEPOSIT, "100", 1, "deposit-usd").copy(currency = "USD"),
            event(LedgerType.DEPOSIT, "100", 1, "deposit-gbp").copy(currency = "GBP"),
            event(LedgerType.BUY, "-20", 2, "buy-us", "ABC", "2", "10")
                .copy(currency = "USD", listingId = "listing-xnas"),
            event(LedgerType.BUY, "-20", 3, "buy-uk", "ABC", "1", "20")
                .copy(currency = "GBP", listingId = "listing-xlON")
        )
        val snapshot = calculate(
            events = events,
            base = "EUR",
            prices = listOf(
                MarketPriceObservation("ABC", "USD", d("11"), 10, "feed-us", listingId = "listing-xnas"),
                MarketPriceObservation("ABC", "GBP", d("22"), 10, "feed-uk", listingId = "listing-xlON")
            ),
            fx = listOf(
                FxObservation("USD", "EUR", d("0.9"), 1, "fx-us-deposit", receivedAtEpochMillis = 1),
                FxObservation("USD", "EUR", d("0.9"), 2, "fx-us-buy", receivedAtEpochMillis = 2),
                FxObservation("USD", "EUR", d("0.9"), 10, "fx-us", receivedAtEpochMillis = 10),
                FxObservation("GBP", "EUR", d("1.1"), 1, "fx-gbp-deposit", receivedAtEpochMillis = 1),
                FxObservation("GBP", "EUR", d("1.1"), 3, "fx-gbp-buy", receivedAtEpochMillis = 3),
                FxObservation("GBP", "EUR", d("1.1"), 10, "fx-gbp", receivedAtEpochMillis = 10)
            )
        )

        val byListing = snapshot.positionExposuresBase.associateBy { it.listingId }
        assertEquals(2, byListing.size)
        assertEquals(0, byListing.getValue("listing-xnas").marketValueBase.compareTo(d("19.8")))
        assertEquals(0, byListing.getValue("listing-xlON").marketValueBase.compareTo(d("24.2")))
        assertEquals("USD", byListing.getValue("listing-xnas").quoteCurrency)
        assertEquals("GBP", byListing.getValue("listing-xlON").quoteCurrency)
        assertEquals(0, snapshot.positionExposuresBase.fold(BigDecimal.ZERO) { sum, exposure ->
            sum.add(exposure.marketValueBase)
        }.compareTo(snapshot.marketValueBase))
    }

    @Test
    fun returnsCashExposureByOriginalCurrencyConvertedToBaseCurrency() {
        val events = listOf(
            event(LedgerType.DEPOSIT, "100", 1, "deposit-eur"),
            event(LedgerType.DEPOSIT, "50", 2, "deposit-usd").copy(currency = "USD")
        )
        val snapshot = calculate(
            events = events,
            base = "EUR",
            fx = listOf(
                FxObservation("USD", "EUR", d("0.9"), 2, "fx-usd-at-deposit", receivedAtEpochMillis = 2),
                FxObservation("USD", "EUR", d("0.9"), 10, "fx-usd-at-valuation", receivedAtEpochMillis = 10)
            )
        )

        val cashByCurrency = snapshot.cashExposuresBase.associateBy { it.currency }
        assertEquals(2, cashByCurrency.size)
        assertEquals(0, cashByCurrency.getValue("EUR").marketValueBase.compareTo(d("100")))
        assertEquals(0, cashByCurrency.getValue("USD").marketValueBase.compareTo(d("45")))
        assertEquals(0, snapshot.cashExposuresBase.fold(BigDecimal.ZERO) { sum, exposure ->
            sum.add(exposure.marketValueBase)
        }.compareTo(snapshot.cashValueBase))
    }

}
