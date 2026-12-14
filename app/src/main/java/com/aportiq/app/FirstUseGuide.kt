package com.aportiq.app

/** The first-use checklist of the Cartera tab (#344): create a portfolio, then register a first deposit. */
class FirstUseGuide private constructor(val steps: List<StepState>, val current: Step) {
    enum class Step(val text: String) {
        CREATE_PORTFOLIO("Crea tu primera cartera (nombre y moneda base)."),
        FIRST_DEPOSIT("Haz tu primer depósito en la pestaña Operaciones.")
    }

    data class StepState(val step: Step, val done: Boolean) {
        val text: String get() = step.text
    }

    companion object {
        /** The guide to show, or null once the portfolio has movements. */
        fun of(portfolioCount: Int, hasLedgerEvents: Boolean): FirstUseGuide? {
            if (portfolioCount > 0 && hasLedgerEvents) return null
            val hasPortfolio = portfolioCount > 0
            return FirstUseGuide(
                steps = listOf(
                    StepState(Step.CREATE_PORTFOLIO, hasPortfolio),
                    StepState(Step.FIRST_DEPOSIT, false)
                ),
                current = if (hasPortfolio) Step.FIRST_DEPOSIT else Step.CREATE_PORTFOLIO
            )
        }
    }
}
