package com.aportiq.app

import com.aportiq.core.domain.ReturnsCoverage

/** Spanish text of the data a time-weighted return rests on (#300); the figures come from the domain. */
object ReturnsCoverageText {
    fun line(coverage: ReturnsCoverage): String =
        "Base del TWR: ${coverage.valuationCount} valoraciones en ${days(coverage.spanDays)} · " +
            "hueco máximo ${days(coverage.longestGapDays)}"

    private fun days(days: Long) = when (days) {
        0L -> "menos de 1 día"
        1L -> "1 día"
        else -> "$days días"
    }
}
