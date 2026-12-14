package com.aportiq.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** #344: a new owner is walked through portfolio → first deposit; the guide disappears once it is done. */
class FirstUseGuideTest {
    @Test fun withoutPortfoliosTheFirstStepIsToCreateOne() {
        val guide = FirstUseGuide.of(portfolioCount = 0, hasLedgerEvents = false)!!
        assertEquals(listOf(false, false), guide.steps.map { it.done })
        assertEquals(FirstUseGuide.Step.CREATE_PORTFOLIO, guide.current)
    }

    @Test fun withAnEmptyPortfolioTheNextStepIsTheFirstDeposit() {
        val guide = FirstUseGuide.of(portfolioCount = 1, hasLedgerEvents = false)!!
        assertEquals(listOf(true, false), guide.steps.map { it.done })
        assertEquals(FirstUseGuide.Step.FIRST_DEPOSIT, guide.current)
        assertEquals("Haz tu primer depósito en la pestaña Operaciones.", guide.steps.last().text)
    }

    @Test fun onceThereAreMovementsThereIsNoGuide() {
        assertNull(FirstUseGuide.of(portfolioCount = 2, hasLedgerEvents = true))
    }
}
