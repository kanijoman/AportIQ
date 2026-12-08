package com.aportiq.core.domain

/**
 * Samples an event-driven equity curve at caller-supplied calendar timestamps.
 * Values are carried forward only from an observation already known at the sample time.
 * No interpolation or future snapshot selection is performed.
 */
object BacktestEquityCurveSampler {
    fun sampleAt(
        equityCurve: List<BacktestEquityPoint>,
        sampleTimestamps: List<Long>,
        maxCarryForwardAgeMillis: Long
    ): List<BacktestEquityPoint> {
        require(equityCurve.isNotEmpty()) { "An equity curve is required" }
        require(sampleTimestamps.isNotEmpty()) { "At least one sample timestamp is required" }
        require(maxCarryForwardAgeMillis >= 0L) { "Maximum carry-forward age cannot be negative" }
        require(equityCurve.zipWithNext().all { (a, b) ->
            b.timestampEpochMillis > a.timestampEpochMillis
        }) { "Equity curve must be strictly chronological" }
        require(sampleTimestamps.all { it >= 0L } &&
            sampleTimestamps.zipWithNext().all { (a, b) -> b > a }) {
            "Sample timestamps must be non-negative, unique and strictly chronological"
        }
        require(sampleTimestamps.last() <= equityCurve.last().timestampEpochMillis) {
            "Sampling cannot extrapolate beyond the last observed equity point"
        }

        return sampleTimestamps.map { sampleTime ->
            val source = equityCurve.lastOrNull { it.timestampEpochMillis <= sampleTime }
                ?: throw IllegalArgumentException("No equity observation exists at or before sample time")
            val sourceTime = source.sourceTimestampEpochMillis
            require(sampleTime - sourceTime <= maxCarryForwardAgeMillis) {
                "Equity snapshot is too stale to carry forward to sample time"
            }
            source.copy(
                timestampEpochMillis = sampleTime,
                sourceTimestampEpochMillis = sourceTime,
                carriedForward = sourceTime < sampleTime
            )
        }
    }
}
