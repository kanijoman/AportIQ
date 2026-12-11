package com.aportiq.app

import com.aportiq.core.domain.CurrencyScale
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The only place that turns amounts, percentages, quantities and dates into UI text (es-ES).
 * Money is BigDecimal end to end: rounded HALF_EVEN to the currency's ISO 4217 minor unit and never
 * routed through Double. The separators are explicit instead of the device locale, so the text is
 * the same on every phone and in JVM tests (CLDR drops the thousands separator on 4-digit numbers).
 */
object UiFormat {
    private const val NBSP = '\u00A0'
    private const val MINUS = '\u2212'
    private const val QUANTITY_DIGITS = 8
    private val currencySymbols = mapOf("EUR" to "€", "USD" to "$", "GBP" to "£")
    private val dateFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT)
    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
    private val dateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm", Locale.ROOT)

    /** `1.234,56 €`; other currencies show their ISO code unless they have a common symbol. */
    fun money(amount: BigDecimal, currency: String, signed: Boolean = false): String {
        val digits = CurrencyScale.fractionDigits(currency)
        return number(amount, digits, signed) + NBSP + (currencySymbols[currency] ?: currency)
    }

    /** [fraction] is a fraction (`0.05` is 5 %); shows `5,00 %`. */
    fun percent(fraction: BigDecimal, digits: Int = 2, signed: Boolean = false): String {
        require(digits >= 0) { "Percent digits cannot be negative" }
        return number(fraction.movePointRight(2), digits, signed) + NBSP + "%"
    }

    /** Up to 8 decimals, without trailing zeros: `0,25`, `1.000,125`, `2`. */
    fun quantity(quantity: BigDecimal): String {
        val rounded = quantity.setScale(QUANTITY_DIGITS, RoundingMode.HALF_EVEN).stripTrailingZeros()
        val digits = rounded.scale().coerceAtLeast(0)
        return number(rounded, digits, signed = false)
    }

    fun date(epochMillis: Long, zone: ZoneId): String =
        dateFormatter.format(Instant.ofEpochMilli(epochMillis).atZone(zone))

    fun time(epochMillis: Long, zone: ZoneId): String =
        timeFormatter.format(Instant.ofEpochMilli(epochMillis).atZone(zone))

    fun dateTime(epochMillis: Long, zone: ZoneId): String =
        dateTimeFormatter.format(Instant.ofEpochMilli(epochMillis).atZone(zone))

    private fun number(value: BigDecimal, digits: Int, signed: Boolean): String {
        val rounded = value.setScale(digits, RoundingMode.HALF_EVEN)
        val symbols = DecimalFormatSymbols(Locale.ROOT).apply {
            decimalSeparator = ','
            groupingSeparator = '.'
        }
        val pattern = if (digits > 0) "#,##0." + "0".repeat(digits) else "#,##0"
        val body = DecimalFormat(pattern, symbols).format(rounded.abs())
        val sign = when {
            rounded.signum() < 0 -> MINUS.toString()
            rounded.signum() > 0 && signed -> "+"
            else -> ""
        }
        return sign + body
    }
}
