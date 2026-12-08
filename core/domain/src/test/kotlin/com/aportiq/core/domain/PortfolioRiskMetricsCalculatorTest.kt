package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortfolioRiskMetricsCalculatorTest {
    private fun d(value: String) = BigDecimal(value)

    @Test
    fun calculatesAnnualizedSampleVolatilityFromPeriodicReturns() {
        val result = PortfolioRiskMetricsCalculator.calculate(
            listOf(
                RiskValuationPoint(0L, d("100")),
                RiskValuationPoint(1L, d("110")),
                RiskValuationPoint(2L, d("99"))
            ),
            periodsPerYear = 252
        )

        val expected = kotlin.math.sqrt(0.02 * 252.0)
        assertEquals(2, result.returnSampleCount)
        assertEquals(252, result.periodsPerYear)
        assertTrue(kotlin.math.abs(result.annualizedVolatility.toDouble() - expected) < 1e-10)
    }

    @Test
    fun reportsMaximumDrawdownAndItsFullRecoveryDuration() {
        val result = PortfolioRiskMetricsCalculator.calculate(
            listOf(
                RiskValuationPoint(0L, d("100")),
                RiskValuationPoint(1L, d("110")),
                RiskValuationPoint(2L, d("88")),
                RiskValuationPoint(3L, d("110"))
            )
        )

        assertEquals(0, result.maximumDrawdown.compareTo(d("0.2")))
        assertEquals(1L, result.maximumDrawdownPeakAtEpochMillis)
        assertEquals(2L, result.maximumDrawdownTroughAtEpochMillis)
        assertEquals(3L, result.maximumDrawdownRecoveryAtEpochMillis)
        assertEquals(2L, result.maximumDrawdownRecoveryDurationMillis)
    }

    @Test
    fun leavesRecoveryUnsetWhenMaximumDrawdownHasNotRecovered() {
        val result = PortfolioRiskMetricsCalculator.calculate(
            listOf(
                RiskValuationPoint(0L, d("100")),
                RiskValuationPoint(1L, d("120")),
                RiskValuationPoint(2L, d("90")),
                RiskValuationPoint(3L, d("100"))
            )
        )

        assertNull(result.maximumDrawdownRecoveryAtEpochMillis)
        assertNull(result.maximumDrawdownRecoveryDurationMillis)
    }

    @Test
    fun reportsPeriodAndNumberOfReturnObservations() {
        val result = PortfolioRiskMetricsCalculator.calculate(
            listOf(
                RiskValuationPoint(10L, d("100")),
                RiskValuationPoint(20L, d("101")),
                RiskValuationPoint(30L, d("102"))
            )
        )

        assertEquals(10L, result.periodStartEpochMillis)
        assertEquals(30L, result.periodEndEpochMillis)
        assertEquals(2, result.returnSampleCount)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInsufficientValuationSample() {
        PortfolioRiskMetricsCalculator.calculate(listOf(RiskValuationPoint(0L, d("100"))))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonIncreasingValuationTimestamps() {
        PortfolioRiskMetricsCalculator.calculate(
            listOf(RiskValuationPoint(1L, d("100")), RiskValuationPoint(1L, d("110")))
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonPositiveEquity() {
        PortfolioRiskMetricsCalculator.calculate(
            listOf(RiskValuationPoint(0L, d("100")), RiskValuationPoint(1L, BigDecimal.ZERO))
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidAnnualizationFrequency() {
        PortfolioRiskMetricsCalculator.calculate(
            listOf(RiskValuationPoint(0L, d("100")), RiskValuationPoint(1L, d("110"))),
            periodsPerYear = 0
        )
    }

    @Test
    fun calculatesAssetClassAndQuoteCurrencyConcentration() {
        val result = PortfolioRiskMetricsCalculator.calculateExposureConcentration(
            listOf(
                RiskExposureInput("asset-a", "EQUITY", "USD", d("60")),
                RiskExposureInput("asset-b", "EQUITY", "USD", d("40")),
                RiskExposureInput("asset-c", "COMMODITY", "EUR", d("100"))
            )
        )

        assertEquals(0, result.totalExposureBase.compareTo(d("200")))
        assertEquals(listOf("asset-c", "asset-a", "asset-b"), result.byAsset.map { it.id })
        assertEquals(0, result.byAsset.first().weight.compareTo(d("0.5")))
        assertEquals(0, result.assetHhi.compareTo(d("0.38")))
        assertEquals(0, result.assetClassHhi.compareTo(d("0.5")))
        assertEquals(0, result.quoteCurrencyHhi.compareTo(d("0.5")))
        assertEquals(0, result.byAssetClass.first { it.id == "EQUITY" }.weight.compareTo(d("0.5")))
        assertEquals(0, result.byQuoteCurrency.first { it.id == "USD" }.weight.compareTo(d("0.5")))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsDuplicateAssetExposure() {
        PortfolioRiskMetricsCalculator.calculateExposureConcentration(
            listOf(
                RiskExposureInput("asset-a", "EQUITY", "USD", d("10")),
                RiskExposureInput("asset-a", "EQUITY", "USD", d("20"))
            )
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMissingClassificationOrCurrency() {
        PortfolioRiskMetricsCalculator.calculateExposureConcentration(
            listOf(RiskExposureInput("asset-a", "", "USD", d("10")))
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNegativeExposure() {
        PortfolioRiskMetricsCalculator.calculateExposureConcentration(
            listOf(RiskExposureInput("asset-a", "EQUITY", "USD", d("-10")))
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsZeroTotalExposure() {
        PortfolioRiskMetricsCalculator.calculateExposureConcentration(
            listOf(RiskExposureInput("asset-a", "EQUITY", "USD", BigDecimal.ZERO))
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsSingleReturnBecauseSampleVolatilityIsUndefined() {
        PortfolioRiskMetricsCalculator.calculate(
            listOf(RiskValuationPoint(0L, d("100")), RiskValuationPoint(1L, d("110")))
        )
    }

    @Test
    fun reportsZeroDrawdownWithoutInventingPeakOrRecoveryDates() {
        val result = PortfolioRiskMetricsCalculator.calculate(
            listOf(
                RiskValuationPoint(0L, d("100")),
                RiskValuationPoint(1L, d("110")),
                RiskValuationPoint(2L, d("120"))
            )
        )

        assertEquals(0, result.maximumDrawdown.compareTo(BigDecimal.ZERO))
        assertNull(result.maximumDrawdownPeakAtEpochMillis)
        assertNull(result.maximumDrawdownTroughAtEpochMillis)
        assertNull(result.maximumDrawdownRecoveryAtEpochMillis)
        assertNull(result.maximumDrawdownRecoveryDurationMillis)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNegativeValuationTimestamp() {
        PortfolioRiskMetricsCalculator.calculate(
            listOf(
                RiskValuationPoint(-1L, d("100")),
                RiskValuationPoint(0L, d("110")),
                RiskValuationPoint(1L, d("105"))
            )
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsLowercaseQuoteCurrency() {
        PortfolioRiskMetricsCalculator.calculateExposureConcentration(
            listOf(RiskExposureInput("asset-a", "EQUITY", "usd", d("10")))
        )
    }

    @Test
    fun assemblesRiskMetricsAndExposureIntoOneBaseCurrencyReport() {
        val report = PortfolioRiskReportCalculator.calculate(
            baseCurrency = "EUR",
            valuations = listOf(
                RiskValuationPoint(10L, d("100")),
                RiskValuationPoint(20L, d("110")),
                RiskValuationPoint(30L, d("99"))
            ),
            exposures = listOf(
                RiskExposureInput("asset-a", "EQUITY", "USD", d("75")),
                RiskExposureInput("asset-b", "METAL", "EUR", d("25"))
            )
        )

        assertEquals("EUR", report.baseCurrency)
        assertEquals(10L, report.metrics.periodStartEpochMillis)
        assertEquals(30L, report.metrics.periodEndEpochMillis)
        assertEquals(2, report.metrics.returnSampleCount)
        assertEquals(0, report.concentration.totalExposureBase.compareTo(d("100")))
        assertEquals(listOf("asset-a", "asset-b"), report.concentration.byAsset.map { it.id })
    }

    @Test(expected = IllegalArgumentException::class)
    fun reportRejectsInvalidBaseCurrency() {
        PortfolioRiskReportCalculator.calculate(
            baseCurrency = "EURO",
            valuations = listOf(
                RiskValuationPoint(0L, d("100")),
                RiskValuationPoint(1L, d("110")),
                RiskValuationPoint(2L, d("105"))
            ),
            exposures = listOf(RiskExposureInput("asset-a", "EQUITY", "EUR", d("10")))
        )
    }


    @Test
    fun externalDepositDoesNotCreateArtificialVolatilityOrDrawdown() {
        val result = PortfolioRiskMetricsCalculator.calculate(
            listOf(
                RiskValuationPoint(0L, d("100")),
                RiskValuationPoint(1L, d("200"), externalFlowSincePrevious = d("100")),
                RiskValuationPoint(2L, d("200"))
            )
        )

        assertEquals(0, result.annualizedVolatility.compareTo(BigDecimal.ZERO))
        assertEquals(0, result.maximumDrawdown.compareTo(BigDecimal.ZERO))
        assertNull(result.maximumDrawdownPeakAtEpochMillis)
        assertNull(result.maximumDrawdownTroughAtEpochMillis)
    }

    @Test
    fun externalWithdrawalDoesNotCreateArtificialDrawdown() {
        val result = PortfolioRiskMetricsCalculator.calculate(
            listOf(
                RiskValuationPoint(0L, d("100")),
                RiskValuationPoint(1L, d("50"), externalFlowSincePrevious = d("-50")),
                RiskValuationPoint(2L, d("50"))
            )
        )

        assertEquals(0, result.annualizedVolatility.compareTo(BigDecimal.ZERO))
        assertEquals(0, result.maximumDrawdown.compareTo(BigDecimal.ZERO))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsExternalFlowOnFirstRiskValuation() {
        PortfolioRiskMetricsCalculator.calculate(
            listOf(
                RiskValuationPoint(0L, d("100"), externalFlowSincePrevious = d("10")),
                RiskValuationPoint(1L, d("110")),
                RiskValuationPoint(2L, d("105"))
            )
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsExternalFlowThatExceedsClosingEquity() {
        PortfolioRiskMetricsCalculator.calculate(
            listOf(
                RiskValuationPoint(0L, d("100")),
                RiskValuationPoint(1L, d("50"), externalFlowSincePrevious = d("60")),
                RiskValuationPoint(2L, d("55"))
            )
        )
    }

}
