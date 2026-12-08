package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BacktestEquityCurveSamplerTest {
    private fun d(value: String) = BigDecimal(value)
    private fun point(time: Long, cash: String, market: String = "0") = BacktestEquityPoint(
        timestampEpochMillis = time,
        cashBase = d(cash),
        marketValueBase = d(market),
        dividendReceivablesBase = BigDecimal.ZERO,
        equityBase = d(cash).add(d(market)),
        realizedPnlBase = BigDecimal.ZERO,
        unrealizedPnlBase = BigDecimal.ZERO
    )

    @Test
    fun samplesOnlyFromTheLatestKnownSnapshotAndMarksForwardCarriedValues() {
        val sampled = BacktestEquityCurveSampler.sampleAt(
            listOf(point(1_000L, "1000"), point(2_500L, "1100"), point(4_000L, "1050")),
            listOf(1_000L, 2_000L, 3_000L, 4_000L),
            maxCarryForwardAgeMillis = 1_000L
        )
        assertEquals(listOf(1_000L, 2_000L, 3_000L, 4_000L), sampled.map { it.timestampEpochMillis })
        assertEquals(listOf(1_000L, 1_000L, 2_500L, 4_000L),
            sampled.map { it.sourceTimestampEpochMillis })
        assertEquals(listOf(false, true, true, false), sampled.map { it.carriedForward })
        assertEquals(0, sampled[2].equityBase.compareTo(d("1100")))
    }

    @Test
    fun rejectsFutureSnapshotsAndStaleCarryForwardInsteadOfInterpolating() {
        assertThrows(IllegalArgumentException::class.java) {
            BacktestEquityCurveSampler.sampleAt(
                listOf(point(2_000L, "1000")),
                listOf(1_000L),
                maxCarryForwardAgeMillis = 1_000L
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            BacktestEquityCurveSampler.sampleAt(
                listOf(point(1_000L, "1000"), point(2_000L, "1100")),
                listOf(3_000L),
                maxCarryForwardAgeMillis = 500L
            )
        }
    }

    @Test
    fun rejectsUnorderedDuplicateOrNegativeSamplingTimestamps() {
        val curve = listOf(point(1_000L, "1000"), point(2_000L, "1100"))
        assertThrows(IllegalArgumentException::class.java) {
            BacktestEquityCurveSampler.sampleAt(curve, listOf(2_000L, 1_000L), 1_000L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            BacktestEquityCurveSampler.sampleAt(curve, listOf(1_000L, 1_000L), 1_000L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            BacktestEquityCurveSampler.sampleAt(curve, listOf(-1L), 1_000L)
        }
    }

    @Test
    fun regularSampleScheduleCanBeUsedByTheRiskMetricsCalculator() {
        val sampled = BacktestEquityCurveSampler.sampleAt(
            listOf(point(1_000L, "1000"), point(2_500L, "1100"), point(4_000L, "1050")),
            listOf(1_000L, 2_000L, 3_000L, 4_000L),
            maxCarryForwardAgeMillis = 1_000L
        )
        val metrics = BacktestRiskMetricsCalculator.calculate(sampled, periodsPerYear = 3)
        assertEquals(0, metrics.totalReturn.compareTo(d("0.05")))
    }
}
