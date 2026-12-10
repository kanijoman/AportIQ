package com.aportiq.app

import java.math.BigDecimal
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class UiFormatTest {
    private fun d(value: String) = BigDecimal(value)
    private val nbsp = "\u00A0"

    @Test
    fun moneyUsesSpanishSeparatorsAndTheMinorUnitOfTheCurrency() {
        assertEquals("1.234,56${nbsp}€", UiFormat.money(d("1234.56"), "EUR"))
        assertEquals("1.234.567,89${nbsp}€", UiFormat.money(d("1234567.891"), "EUR"))
        assertEquals("1.235${nbsp}JPY", UiFormat.money(d("1234.6"), "JPY"))
        assertEquals("1.234,568${nbsp}KWD", UiFormat.money(d("1234.5678"), "KWD"))
        assertEquals("1.234,56${nbsp}$", UiFormat.money(d("1234.56"), "USD"))
        assertEquals("0,00${nbsp}€", UiFormat.money(BigDecimal.ZERO, "EUR"))
    }

    @Test
    fun moneyRoundsHalfEvenWithoutGoingThroughDouble() {
        assertEquals("0,12${nbsp}€", UiFormat.money(d("0.125"), "EUR"))
        assertEquals("0,14${nbsp}€", UiFormat.money(d("0.135"), "EUR"))
        assertEquals("12.345.678.901.234.567,89${nbsp}€", UiFormat.money(d("12345678901234567.894"), "EUR"))
    }

    @Test
    fun signedMoneyAlwaysShowsThePlusOrTheTrueMinusSign() {
        assertEquals("+10,50${nbsp}€", UiFormat.money(d("10.5"), "EUR", signed = true))
        assertEquals("−10,50${nbsp}€", UiFormat.money(d("-10.5"), "EUR", signed = true))
        assertEquals("0,00${nbsp}€", UiFormat.money(BigDecimal.ZERO, "EUR", signed = true))
        assertEquals("−10,50${nbsp}€", UiFormat.money(d("-10.5"), "EUR"))
    }

    @Test
    fun aNegativeValueThatRoundsToZeroShowsNoSign() {
        assertEquals("0,00${nbsp}€", UiFormat.money(d("-0.001"), "EUR", signed = true))
        assertEquals("0,00${nbsp}€", UiFormat.money(d("-0.001"), "EUR"))
    }

    @Test
    fun percentTakesAFractionAndUsesSpanishFormat() {
        assertEquals("12,35${nbsp}%", UiFormat.percent(d("0.123456")))
        assertEquals("+5,00${nbsp}%", UiFormat.percent(d("0.05"), signed = true))
        assertEquals("−0,50${nbsp}%", UiFormat.percent(d("-0.005"), signed = true))
        assertEquals("1.234,0${nbsp}%", UiFormat.percent(d("12.34"), digits = 1))
        assertEquals("100${nbsp}%", UiFormat.percent(BigDecimal.ONE, digits = 0))
    }

    @Test
    fun quantityKeepsSignificantDecimalsAndDropsTrailingZeros() {
        assertEquals("2", UiFormat.quantity(d("2.000")))
        assertEquals("0,25", UiFormat.quantity(d("0.250")))
        assertEquals("1.000,125", UiFormat.quantity(d("1000.125")))
        assertEquals("0,12345679", UiFormat.quantity(d("0.123456789")))
        assertEquals("0", UiFormat.quantity(d("0.000")))
    }

    @Test
    fun datesUseTheGivenZoneAndTheSpanishDayMonthYearOrder() {
        val instant = java.time.Instant.parse("2026-12-10T23:30:00Z").toEpochMilli()
        assertEquals("10/12/2026", UiFormat.date(instant, ZoneId.of("UTC")))
        assertEquals("11/12/2026", UiFormat.date(instant, ZoneId.of("Europe/Madrid")))
        assertEquals("11/12/2026 00:30", UiFormat.dateTime(instant, ZoneId.of("Europe/Madrid")))
    }

    @Test
    fun rejectsAnInvalidCurrencyInsteadOfGuessingAScale() {
        val error = assertThrows(IllegalArgumentException::class.java) { UiFormat.money(d("1"), "euro") }
        assertEquals("Unknown currency code for rounding: euro", error.message)
    }
}
