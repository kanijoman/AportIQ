package com.aportiq.core.domain

/**
 * A half-open time interval [startInclusive, endExclusive). Half-open windows
 * make adjacent partitions unambiguous: a boundary observation belongs to
 * exactly one partition.
 */
data class BacktestTimeWindow(
    val startInclusive: Long,
    val endExclusive: Long
) {
    init {
        require(startInclusive >= 0L && endExclusive > startInclusive) {
            "Backtest time window must be non-empty and non-negative"
        }
    }
}

/**
 * Expanding-window walk-forward configuration. The training set grows on each
 * fold; validation and out-of-sample test windows have fixed lengths.
 *
 * The step must be at least as large as the test duration so out-of-sample
 * windows never overlap. Embargo gaps are excluded from all three partitions.
 */
data class BacktestWalkForwardConfig(
    val initialTrainingDurationMillis: Long,
    val validationDurationMillis: Long,
    val testDurationMillis: Long,
    val stepDurationMillis: Long,
    val embargoDurationMillis: Long = 0L
)

data class BacktestWalkForwardFold(
    val foldIndex: Int,
    val training: BacktestTimeWindow,
    val validation: BacktestTimeWindow,
    val test: BacktestTimeWindow
)

/**
 * Builds deterministic chronological train/validation/test folds.
 *
 * The training interval is expanding from the requested start. Each validation
 * and test interval is strictly later than the preceding partition, with the
 * configured embargo excluded at both boundaries. Only complete test windows
 * are returned; no data is silently clipped to the requested end.
 *
 * This planner partitions timestamps only. Callers remain responsible for
 * using point-in-time data availability and for preventing survivorship bias
 * inside each supplied dataset.
 */
object BacktestWalkForwardPlanner {
    fun plan(
        startAtEpochMillis: Long,
        endAtEpochMillis: Long,
        config: BacktestWalkForwardConfig
    ): List<BacktestWalkForwardFold> {
        require(startAtEpochMillis >= 0L && endAtEpochMillis > startAtEpochMillis) {
            "Walk-forward period must be non-empty and non-negative"
        }
        require(config.initialTrainingDurationMillis > 0L &&
            config.validationDurationMillis > 0L &&
            config.testDurationMillis > 0L) {
            "Training, validation and test durations must be positive"
        }
        require(config.stepDurationMillis >= config.testDurationMillis) {
            "Walk-forward step cannot be shorter than the test duration"
        }
        require(config.embargoDurationMillis >= 0L) {
            "Walk-forward embargo cannot be negative"
        }

        fun addExact(left: Long, right: Long): Long =
            try {
                Math.addExact(left, right)
            } catch (_: ArithmeticException) {
                throw IllegalArgumentException("Walk-forward timestamp overflow")
            }

        var validationStart = addExact(
            startAtEpochMillis,
            addExact(config.initialTrainingDurationMillis, config.embargoDurationMillis)
        )
        val folds = mutableListOf<BacktestWalkForwardFold>()

        while (true) {
            val trainingEnd = validationStart - config.embargoDurationMillis
            val validationEnd = addExact(validationStart, config.validationDurationMillis)
            val testStart = addExact(validationEnd, config.embargoDurationMillis)
            val testEnd = addExact(testStart, config.testDurationMillis)
            if (testEnd > endAtEpochMillis) break

            folds += BacktestWalkForwardFold(
                foldIndex = folds.size,
                training = BacktestTimeWindow(startAtEpochMillis, trainingEnd),
                validation = BacktestTimeWindow(validationStart, validationEnd),
                test = BacktestTimeWindow(testStart, testEnd)
            )
            validationStart = addExact(validationStart, config.stepDurationMillis)
        }
        return folds
    }
}
