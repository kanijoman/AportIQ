package com.aportiq.app

import com.aportiq.core.domain.AportIqRiskPolicy
import com.aportiq.core.domain.RiskProfileStatus
import com.aportiq.core.domain.RiskProfileValidator
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** #286: the risk-profile form speaks percentages and days; the profile stores fractions and milliseconds. */
class RiskProfileFormTest {
    private val day = 86_400_000L

    private fun input(
        riskPerTrade: String = "1",
        dailyLoss: String = "3,5",
        dataAgeDays: String = "3",
        ordersPerDay: String = "5",
        active: Boolean = true
    ) = RiskProfileFormInput(
        maxRiskPerTradePct = riskPerTrade, maxOrderExposurePct = "10", maxInstrumentExposurePct = "20",
        maxPortfolioExposurePct = "90", maxDailyLossPct = dailyLoss, maxDrawdownPct = "20",
        maxDataAgeDays = dataAgeDays, maxPriceDeviationBps = "50", maxOrdersPerDay = ordersPerDay, active = active
    )

    @Test fun convertsPercentagesAndDaysIntoTheStoredPortfolioProfile() {
        val profile = RiskProfileForm.toProfile("p1", "EUR", input())

        assertEquals("portfolio-p1", profile.profileId)
        assertEquals("p1", profile.portfolioId)
        assertNull(profile.strategyId)
        assertEquals(RiskProfileStatus.ACTIVE, profile.status)
        assertEquals(0, BigDecimal("0.01").compareTo(profile.maxRiskPerTradePct))
        assertEquals(0, BigDecimal("0.035").compareTo(profile.maxDailyLossPct))
        assertEquals(0, BigDecimal("0.9").compareTo(profile.maxPortfolioExposurePct))
        assertEquals(3 * day, profile.maxDataAgeMillis)
        assertEquals(5, profile.maxOrdersPerWindow)
        assertEquals(AportIqRiskPolicy.guardrails.orderWindowMillis, profile.orderWindowMillis)
        RiskProfileValidator.validate(profile.copy(version = 1), AportIqRiskPolicy.guardrails)
    }

    @Test fun aDisabledProfileIsStoredAsDisabled() {
        assertEquals(RiskProfileStatus.DISABLED, RiskProfileForm.toProfile("p1", "EUR", input(active = false)).status)
    }

    @Test fun withoutAProfileTheFormStartsAtTheShippedCeilingsAndRoundTrips() {
        val initial = RiskProfileForm.initial(null)
        assertEquals("2", initial.maxRiskPerTradePct)
        assertEquals("4", initial.maxDataAgeDays)
        assertEquals("10", initial.maxOrdersPerDay)

        val profile = RiskProfileForm.toProfile("p1", "EUR", initial)
        assertEquals(initial, RiskProfileForm.initial(profile))
    }

    @Test fun aValueAboveItsCeilingIsRejectedNamingTheFieldAndTheCeiling() {
        val failure = assertThrows(IllegalArgumentException::class.java) {
            RiskProfileForm.toProfile("p1", "EUR", input(riskPerTrade = "2.5"))
        }
        assertTrue(failure.message, failure.message!!.contains("Riesgo máximo por operación"))
        assertTrue(failure.message, failure.message!!.contains("2 %"))
    }

    @Test fun zeroUnreadableOrFractionalCountsAreRejected() {
        for (bad in listOf(input(riskPerTrade = "0"), input(dailyLoss = "abc"), input(dataAgeDays = "1.5"),
            input(ordersPerDay = "11"))) {
            assertThrows(IllegalArgumentException::class.java) { RiskProfileForm.toProfile("p1", "EUR", bad) }
        }
    }

    @Test fun summaryWarnsThatWithoutAnActiveProfileNothingIsApproved() {
        assertTrue(RiskProfileForm.summary(null).contains("se rechazan"))
        val disabled = RiskProfileForm.toProfile("p1", "EUR", input(active = false)).copy(version = 2)
        assertTrue(RiskProfileForm.summary(disabled).contains("se rechazan"))
        val active = RiskProfileForm.toProfile("p1", "EUR", input()).copy(version = 3)
        assertTrue(RiskProfileForm.summary(active).contains("versión 3"))
    }

    /** #300: the draft survives rotation and process death, so its saver must round-trip every field. */
    @Test fun theDraftRoundTripsThroughItsSaver() {
        val draft = input(riskPerTrade = "0,5", dailyLoss = "2", active = false)
        val saved = with(RiskProfileFormInput.Saver) {
            androidx.compose.runtime.saveable.SaverScope { true }.save(draft)
        }
        assertEquals(draft, RiskProfileFormInput.Saver.restore(requireNotNull(saved)))
    }
}
