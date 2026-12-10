package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CurrencyScaleTest {
    private fun d(value: String) = BigDecimal(value)

    @Test
    fun usesTheIso4217MinorUnitsOfEachCurrency() {
        assertEquals(2, CurrencyScale.fractionDigits("EUR"))
        assertEquals(0, CurrencyScale.fractionDigits("JPY"))
        assertEquals(3, CurrencyScale.fractionDigits("KWD"))
    }

    @Test
    fun roundsHalfEvenToTheMinorUnitAtTheBoundary() {
        assertEquals(d("0.12"), CurrencyScale.round(d("0.125"), "EUR"))
        assertEquals(d("0.14"), CurrencyScale.round(d("0.135"), "EUR"))
        assertEquals(d("-0.12"), CurrencyScale.round(d("-0.125"), "EUR"))
        assertEquals(d("1235"), CurrencyScale.round(d("1234.5000001"), "JPY"))
        assertEquals(d("10.00"), CurrencyScale.round(d("10"), "EUR"))
    }

    @Test
    fun rejectsCurrenciesItDoesNotKnowInsteadOfGuessingAScale() {
        val error = assertThrows(IllegalArgumentException::class.java) { CurrencyScale.fractionDigits("ZZZ") }
        assertEquals("Unknown currency code for rounding: ZZZ", error.message)
        assertThrows(IllegalArgumentException::class.java) { CurrencyScale.fractionDigits("eur") }
    }
}
