package com.aportiq.core.domain

/** The valuations a time-weighted return rests on (#300): how many, over what span, and the widest gap between them. */
data class ReturnsCoverage(
    val valuationCount: Int,
    val spanMillis: Long,
    val longestGapMillis: Long
) {
    val spanDays: Long get() = spanMillis / DAY_MILLIS
    val longestGapDays: Long get() = longestGapMillis / DAY_MILLIS

    companion object {
        private const val DAY_MILLIS = 86_400_000L

        fun of(valuations: List<PortfolioValuation>): ReturnsCoverage {
            require(valuations.size >= 2) { "Coverage needs at least two valuations" }
            val instants = valuations.map { it.valuationAtEpochMillis }.sorted()
            return ReturnsCoverage(
                valuationCount = instants.size,
                spanMillis = instants.last() - instants.first(),
                longestGapMillis = instants.zipWithNext { a, b -> b - a }.max()
            )
        }
    }
}
