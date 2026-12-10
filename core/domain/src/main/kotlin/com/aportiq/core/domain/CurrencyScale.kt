package com.aportiq.core.domain

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Currency

/**
 * Money rounding policy: amounts that become cash (fills, fees) are rounded HALF_EVEN to the
 * ISO 4217 minor unit of their currency at the boundary where they are booked. Prices, rates
 * and quantities are not money and keep their own precision.
 */
object CurrencyScale {
    fun fractionDigits(currency: String): Int {
        require(currency.matches(Regex("[A-Z]{3}"))) { "Unknown currency code for rounding: $currency" }
        val digits = try {
            Currency.getInstance(currency).defaultFractionDigits
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("Unknown currency code for rounding: $currency")
        }
        require(digits >= 0) { "Currency has no minor unit for rounding: $currency" }
        return digits
    }

    fun round(amount: BigDecimal, currency: String): BigDecimal =
        amount.setScale(fractionDigits(currency), RoundingMode.HALF_EVEN)
}
