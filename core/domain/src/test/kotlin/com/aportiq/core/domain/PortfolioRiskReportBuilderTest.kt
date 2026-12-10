package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PortfolioRiskReportBuilderTest {
    private fun d(value: String) = BigDecimal(value)

    private fun snapshot(
        at: Long,
        equity: String,
        positionExposure: String? = null,
        cashExposure: String = "20",
        fxPolicy: String = "fx-selection-v1"
    ): PortfolioPerformanceSnapshot {
        val resolvedPositionExposure = positionExposure?.let(::d) ?: d(equity).subtract(d(cashExposure))
        return PortfolioPerformanceSnapshot(
        baseCurrency = "EUR",
        valuationAtEpochMillis = at,
        fxSelectionPolicyVersion = fxPolicy,
        cashValueBase = d(cashExposure),
        marketValueBase = resolvedPositionExposure,
        totalEquityBase = d(equity),
        openCostBasisBase = d("70"),
        realizedPnlBase = BigDecimal.ZERO,
        unrealizedPnlBase = d("10"),
        feesBase = BigDecimal.ZERO,
        externalFlowsBase = BigDecimal.ZERO,
        marketDataUsed = listOf(
            MarketPriceObservation("instrument-1", "USD", d("100"), at, "EODHD", listingId = "listing-1")
        ),
        fxDataUsed = listOf(
            FxObservation("USD", "EUR", d("0.9"), at, "fx-usd", receivedAtEpochMillis = at)
        ),
        positionExposuresBase = listOf(
            PositionExposureValue("instrument-1", "listing-1", "USD", resolvedPositionExposure)
        ),
        cashExposuresBase = listOf(CashExposureValue("EUR", d(cashExposure)))
        )
    }

    private fun classification(
        assetClass: AssetClass = AssetClass.EQUITY,
        verifiedAt: Long = 0L,
        validFrom: Long = 0L,
        validTo: Long? = null
    ) = VerifiedAssetClassification(
        instrumentId = "instrument-1",
        assetClass = assetClass,
        taxonomyVersion = ASSET_CLASS_TAXONOMY_VERSION,
        sourceId = "USER_CONFIRMATION",
        verifiedAtEpochMillis = verifiedAt,
        verificationMethod = ClassificationVerificationMethod.USER_CONFIRMED,
        validFromEpochMillis = validFrom,
        validToEpochMillis = validTo
    )

    @Test
    fun assemblesRiskReportFromConsistentDailySnapshotsAndVerifiedCurrentExposures() {
        val report = PortfolioRiskReportBuilder.calculate(
            snapshots = listOf(
                snapshot(0L, "100"),
                snapshot(86_400_000L, "110"),
                snapshot(172_800_000L, "99", positionExposure = "80", cashExposure = "19")
            ),
            classifications = mapOf("instrument-1" to classification()),
            knowledgeAtEpochMillis = 172_800_000L
        )

        assertEquals("EUR", report.baseCurrency)
        assertEquals(2, report.metrics.returnSampleCount)
        assertEquals(172_800_000L, report.metrics.periodEndEpochMillis)
        assertEquals(listOf("instrument:instrument-1", "cash:EUR"), report.concentration.byAsset.map { it.id })
        assertEquals(setOf("EQUITY", "CASH"), report.concentration.byAssetClass.map { it.id }.toSet())
        assertEquals(setOf("USD", "EUR"), report.concentration.byQuoteCurrency.map { it.id }.toSet())
        assertEquals(0, report.concentration.totalExposureBase.compareTo(d("99")))
    }

    @Test
    fun rejectsMissingClassificationForAnyOpenPosition() {
        assertThrows(IllegalArgumentException::class.java) {
            PortfolioRiskReportBuilder.calculate(
                snapshots = listOf(
                    snapshot(0L, "100"),
                    snapshot(86_400_000L, "110"),
                    snapshot(172_800_000L, "99")
                ),
                classifications = emptyMap(),
                knowledgeAtEpochMillis = 172_800_000L
            )
        }
    }

    @Test
    fun rejectsClassificationNotYetKnownAtReportKnowledgeTime() {
        assertThrows(IllegalArgumentException::class.java) {
            PortfolioRiskReportBuilder.calculate(
                snapshots = listOf(
                    snapshot(0L, "100"),
                    snapshot(86_400_000L, "110"),
                    snapshot(172_800_000L, "99")
                ),
                classifications = mapOf("instrument-1" to classification(verifiedAt = 172_800_001L)),
                knowledgeAtEpochMillis = 172_800_000L
            )
        }
    }

    @Test
    fun rejectsClassificationNotEffectiveAtCurrentValuation() {
        assertThrows(IllegalArgumentException::class.java) {
            PortfolioRiskReportBuilder.calculate(
                snapshots = listOf(
                    snapshot(0L, "100"),
                    snapshot(86_400_000L, "110"),
                    snapshot(172_800_000L, "99")
                ),
                classifications = mapOf("instrument-1" to classification(validFrom = 172_800_001L)),
                knowledgeAtEpochMillis = 172_800_000L
            )
        }
    }

    @Test
    fun aMissedDailySnapshotNoLongerInvalidatesTheReportRegression() {
        val report = PortfolioRiskReportBuilder.calculate(
            snapshots = listOf(
                snapshot(0L, "100"),
                snapshot(DAY, "110"),
                snapshot(3 * DAY, "99")
            ),
            classifications = mapOf("instrument-1" to classification()),
            knowledgeAtEpochMillis = 3 * DAY
        )

        assertEquals(2, report.metrics.returnSampleCount)
        assertEquals(1, report.missingDailyObservations)
    }

    @Test
    fun keepsOnlyTheLastSnapshotOfEachUtcDay() {
        val report = PortfolioRiskReportBuilder.calculate(
            snapshots = listOf(
                snapshot(0L, "100"),
                snapshot(DAY + 1_000L, "110"),
                snapshot(DAY + 6 * HOUR, "120"),
                snapshot(2 * DAY, "105")
            ),
            classifications = mapOf("instrument-1" to classification()),
            knowledgeAtEpochMillis = 2 * DAY,
            periodsPerYear = 365
        )

        assertEquals(2, report.metrics.returnSampleCount)
        assertEquals(0, report.missingDailyObservations)
        val expected = expectedVolatility(listOf(0.2, -0.125), listOf(1.0, 1.0), 365)
        assertEquals(expected, report.metrics.annualizedVolatility.toDouble(), 1e-9)
    }

    @Test
    fun aGapReturnIsScaledByItsDurationInsteadOfCountedAsADailyReturnRegression() {
        val report = PortfolioRiskReportBuilder.calculate(
            snapshots = listOf(snapshot(0L, "100"), snapshot(DAY, "110"), snapshot(3 * DAY, "99")),
            classifications = mapOf("instrument-1" to classification()),
            knowledgeAtEpochMillis = 3 * DAY,
            periodsPerYear = 365
        )

        val expected = expectedVolatility(listOf(0.1, -0.1), listOf(1.0, 2.0), 365)
        assertEquals(expected, report.metrics.annualizedVolatility.toDouble(), 1e-9)
    }

    private fun expectedVolatility(returns: List<Double>, periods: List<Double>, periodsPerYear: Int): Double {
        val scaled = returns.zip(periods) { r, p -> r / Math.sqrt(p) }
        val mean = scaled.average()
        val variance = scaled.sumOf { (it - mean) * (it - mean) } / (scaled.size - 1)
        return Math.sqrt(variance * periodsPerYear)
    }

    @Test
    fun movingWindowKeepsOnlyTheLastDaysOfHistory() {
        val report = PortfolioRiskReportBuilder.calculate(
            snapshots = (0..5).map { snapshot(it * DAY, (100 + it).toString()) },
            classifications = mapOf("instrument-1" to classification()),
            knowledgeAtEpochMillis = 5 * DAY,
            windowDays = 2
        )

        assertEquals(2, report.metrics.returnSampleCount)
        assertEquals(3 * DAY, report.metrics.periodStartEpochMillis)
    }

    @Test
    fun acceptsDailySnapshotsWithWorkManagerSchedulingJitterWithinTolerance() {
        val report = PortfolioRiskReportBuilder.calculate(
            snapshots = listOf(
                snapshot(0L, "100"),
                snapshot(86_400_000L, "110"),
                snapshot(176_400_000L, "105")
            ),
            classifications = mapOf("instrument-1" to classification()),
            knowledgeAtEpochMillis = 176_400_000L,
            periodsPerYear = 365
        )
        assertEquals(365, report.metrics.periodsPerYear)
        assertEquals(2, report.metrics.returnSampleCount)
    }

    @Test
    fun rejectsStaleLatestSnapshotWhenBuildingCurrentPortfolioReport() {
        assertThrows(IllegalArgumentException::class.java) {
            PortfolioRiskReportBuilder.calculate(
                snapshots = listOf(
                    snapshot(0L, "100"),
                    snapshot(86_400_000L, "110"),
                    snapshot(172_800_000L, "99")
                ),
                classifications = mapOf("instrument-1" to classification()),
                knowledgeAtEpochMillis = 172_800_000L + 2L * 86_400_000L,
                maxSnapshotAgeMillis = 86_400_000L
            )
        }
    }

    @Test
    fun rejectsExposureTotalsThatDoNotReconcileWithValuation() {
        assertThrows(IllegalArgumentException::class.java) {
            PortfolioRiskReportBuilder.calculate(
                snapshots = listOf(
                    snapshot(0L, "100"),
                    snapshot(86_400_000L, "110"),
                    snapshot(172_800_000L, "99", positionExposure = "79", cashExposure = "19")
                ),
                classifications = mapOf("instrument-1" to classification()),
                knowledgeAtEpochMillis = 172_800_000L
            )
        }
    }

    @Test
    fun rejectsDifferentFxPolicyVersionsAcrossTheHistory() {
        assertThrows(IllegalArgumentException::class.java) {
            PortfolioRiskReportBuilder.calculate(
                snapshots = listOf(
                    snapshot(0L, "100"),
                    snapshot(86_400_000L, "110", fxPolicy = "fx-selection-v2"),
                    snapshot(172_800_000L, "99")
                ),
                classifications = mapOf("instrument-1" to classification()),
                knowledgeAtEpochMillis = 172_800_000L
            )
        }
    }

    @Test
    fun rejectsForeignCurrencyExposureWithoutPointInTimeFxProvenance() {
        assertThrows(IllegalArgumentException::class.java) {
            PortfolioRiskReportBuilder.calculate(
                snapshots = listOf(
                    snapshot(0L, "100").copy(fxDataUsed = emptyList()),
                    snapshot(86_400_000L, "110").copy(fxDataUsed = emptyList()),
                    snapshot(172_800_000L, "99", positionExposure = "80", cashExposure = "19")
                        .copy(fxDataUsed = emptyList())
                ),
                classifications = mapOf("instrument-1" to classification()),
                knowledgeAtEpochMillis = 172_800_000L
            )
        }
    }

    @Test
    fun rejectsCashClassAssignedToAnInstrument() {
        assertThrows(IllegalArgumentException::class.java) {
            PortfolioRiskReportBuilder.calculate(
                snapshots = listOf(
                    snapshot(0L, "100"),
                    snapshot(86_400_000L, "110"),
                    snapshot(172_800_000L, "99", positionExposure = "80", cashExposure = "19")
                ),
                classifications = mapOf("instrument-1" to classification(assetClass = AssetClass.CASH)),
                knowledgeAtEpochMillis = 172_800_000L
            )
        }
    }


    @Test
    fun rejectsMarketObservationReceivedBeforeItsMarketTimestamp() {
        val invalidMarketObservation = MarketPriceObservation(
            instrumentId = "instrument-1",
            currency = "USD",
            price = d("100"),
            observedAtEpochMillis = 10L,
            source = "EODHD",
            receivedAtEpochMillis = 9L,
            listingId = "listing-1"
        )
        assertThrows(IllegalArgumentException::class.java) {
            PortfolioRiskReportBuilder.calculate(
                snapshots = listOf(
                    snapshot(0L, "100").copy(marketDataUsed = listOf(invalidMarketObservation)),
                    snapshot(86_400_000L, "110"),
                    snapshot(172_800_000L, "99", positionExposure = "80", cashExposure = "19")
                ),
                classifications = mapOf("instrument-1" to classification()),
                knowledgeAtEpochMillis = 172_800_000L
            )
        }
    }


    @Test
    fun rejectsFxObservationReceivedBeforeItsMarketTimestamp() {
        val invalidFx = FxObservation(
            baseCurrency = "USD",
            quoteCurrency = "EUR",
            rate = d("0.9"),
            observedAtEpochMillis = 0L,
            source = "fx-usd",
            receivedAtEpochMillis = -1L
        )
        assertThrows(IllegalArgumentException::class.java) {
            PortfolioRiskReportBuilder.calculate(
                snapshots = listOf(
                    snapshot(0L, "100").copy(fxDataUsed = listOf(invalidFx)),
                    snapshot(86_400_000L, "110"),
                    snapshot(172_800_000L, "99", positionExposure = "80", cashExposure = "19")
                ),
                classifications = mapOf("instrument-1" to classification()),
                knowledgeAtEpochMillis = 172_800_000L
            )
        }
    }


    @Test
    fun rejectsStaleFxForCurrentForeignExposureEvenIfThatObservationWasUsedHistorically() {
        val staleFx = FxObservation(
            baseCurrency = "USD",
            quoteCurrency = "EUR",
            rate = d("0.9"),
            observedAtEpochMillis = 0L,
            source = "fx-usd-historical",
            receivedAtEpochMillis = 0L
        )
        assertThrows(IllegalArgumentException::class.java) {
            PortfolioRiskReportBuilder.calculate(
                snapshots = listOf(
                    snapshot(0L, "100"),
                    snapshot(86_400_000L, "110").copy(fxDataUsed = listOf(staleFx)),
                    snapshot(172_800_000L, "99", positionExposure = "80", cashExposure = "19")
                ),
                classifications = mapOf("instrument-1" to classification()),
                knowledgeAtEpochMillis = 172_800_000L,
                maxDataAgeMillis = 1L
            )
        }
    }


    private fun multiListingSnapshot(
        at: Long,
        equity: String,
        firstListing: String,
        secondListing: String,
        cash: String
    ): PortfolioPerformanceSnapshot {
        val marketTotal = d(firstListing).add(d(secondListing))
        return snapshot(
            at = at,
            equity = equity,
            positionExposure = marketTotal.toPlainString(),
            cashExposure = cash
        ).copy(
            marketDataUsed = listOf(
                MarketPriceObservation("instrument-1", "USD", d("100"), at, "EODHD", listingId = "listing-us"),
                MarketPriceObservation("instrument-1", "GBP", d("100"), at, "EODHD", listingId = "listing-uk")
            ),
            fxDataUsed = listOf(
                FxObservation("USD", "EUR", d("0.9"), at, "fx-usd", receivedAtEpochMillis = at),
                FxObservation("GBP", "EUR", d("1.1"), at, "fx-gbp", receivedAtEpochMillis = at)
            ),
            positionExposuresBase = listOf(
                PositionExposureValue("instrument-1", "listing-us", "USD", d(firstListing)),
                PositionExposureValue("instrument-1", "listing-uk", "GBP", d(secondListing))
            )
        )
    }

    @Test
    fun aggregatesOneInstrumentAcrossListingsButKeepsQuoteCurrencyConcentrationSeparate() {
        val report = PortfolioRiskReportBuilder.calculate(
            snapshots = listOf(
                multiListingSnapshot(0L, "100", "60", "20", "20"),
                multiListingSnapshot(86_400_000L, "110", "70", "20", "20"),
                multiListingSnapshot(172_800_000L, "99", "50", "30", "19")
            ),
            classifications = mapOf("instrument-1" to classification()),
            knowledgeAtEpochMillis = 172_800_000L
        )

        val asset = report.concentration.byAsset.single { it.id == "instrument:instrument-1" }
        assertEquals(0, asset.marketValueBase.compareTo(d("80")))
        assertEquals(2, report.concentration.byAsset.size)
        assertEquals(
            setOf("USD", "GBP", "EUR"),
            report.concentration.byQuoteCurrency.map { it.id }.toSet()
        )
        assertEquals(
            0,
            report.concentration.byQuoteCurrency.single { it.id == "USD" }.marketValueBase.compareTo(d("50"))
        )
        assertEquals(
            0,
            report.concentration.byQuoteCurrency.single { it.id == "GBP" }.marketValueBase.compareTo(d("30"))
        )
    }


    @Test
    fun usesFlowAdjustedTwrReturnsForRiskMetrics() {
        val report = PortfolioRiskReportBuilder.calculate(
            snapshots = listOf(
                snapshot(0L, "100").copy(externalFlowsBase = BigDecimal.ZERO),
                snapshot(86_400_000L, "200").copy(externalFlowsBase = d("100")),
                snapshot(172_800_000L, "200").copy(externalFlowsBase = d("100"))
            ),
            classifications = mapOf("instrument-1" to classification()),
            knowledgeAtEpochMillis = 172_800_000L
        )

        assertEquals(0, report.metrics.annualizedVolatility.compareTo(BigDecimal.ZERO))
        assertEquals(0, report.metrics.maximumDrawdown.compareTo(BigDecimal.ZERO))
    }


    private companion object {
        const val HOUR = 3_600_000L
        const val DAY = 24 * HOUR
    }
}
