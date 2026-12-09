package com.aportiq.core.data

import com.aportiq.core.domain.MarketSessionOverride
import com.aportiq.core.domain.MarketSessionOverrideType
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/**
 * Resolves regular US equity sessions from EODHD exchange metadata, including
 * working days and provider holiday/early-close records. User-recorded official
 * overrides are applied by MIC and session date.
 */
class EodhdPaperSessionCalendar(
    private val apiToken: String,
    private val httpGet: suspend (String) -> String = { url ->
        UrlConnectionTextHttpClient(
            connectTimeoutMillis = 10_000,
            readTimeoutMillis = 20_000,
            userAgent = "AportIQ/0.1",
            acceptHeader = "application/json"
        ).get(url)
    },
    private val sessionOverrideLookup: suspend (String, LocalDate) -> MarketSessionOverride? = { _, _ -> null }
) {
    private val cache = mutableMapOf<String, ExchangeCalendar>()
    private val cacheMutex = Mutex()

    init {
        require(apiToken.isNotBlank()) { "EODHD API token is required" }
    }

    suspend fun sessionWindow(target: PaperQuoteTarget, date: LocalDate): PaperQuoteSessionWindow? {
        if (target.providerExchange != "US" || target.mic !in SUPPORTED_MICS) {
            throw MarketPriceProviderException(
                "Only XNAS/XNYS sessions are supported by this EODHD calendar adapter",
                retryable = false
            )
        }
        if (target.timezone != US_EASTERN_ZONE) {
            throw MarketPriceProviderException(
                "US listing timezone must be America/New_York",
                retryable = false
            )
        }
        val calendar = exchangeCalendar(target.providerExchange)
        if (calendar.timezone != target.timezone) {
            throw MarketPriceProviderException(
                "Listing timezone does not match EODHD exchange calendar",
                retryable = false
            )
        }
        if (date.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() } !in calendar.workingDays) {
            return null
        }

        val providerHoliday = calendar.holidays.optJSONObject(date.toString())
        val override = sessionOverrideLookup(target.mic, date)
        if (override != null) {
            require(override.exchangeCode == target.mic && override.sessionDate == date) {
                "Market session override does not match listing MIC and session date"
            }
        }

        val closeTime = if (override != null) {
            when (override.type) {
                MarketSessionOverrideType.FULL_CLOSURE -> null
                MarketSessionOverrideType.EARLY_CLOSE,
                MarketSessionOverrideType.SUSPENSION -> override.finalCloseTimeLocal
            }
        } else {
            when (providerHoliday?.optString("Type")) {
                "Official" -> null
                "EarlyClose" -> parseTime(providerHoliday.getString("EarlyClose"), "Provider early close")
                else -> calendar.regularClose
            }
        } ?: return null

        require(closeTime > calendar.regularOpen) { "Resolved market close must follow the regular open" }
        val zone = ZoneId.of(calendar.timezone)
        return PaperQuoteSessionWindow(
            opensAtEpochMillis = date.atTime(calendar.regularOpen).atZone(zone).toInstant().toEpochMilli(),
            closesAtEpochMillis = date.atTime(closeTime).atZone(zone).toInstant().toEpochMilli()
        )
    }

    private suspend fun exchangeCalendar(exchangeCode: String): ExchangeCalendar {
        return cacheMutex.withLock {
            cache[exchangeCode]?.let { return@withLock it }
            val url = "https://eodhd.com/api/v2/exchange-details/${encode(exchangeCode)}?api_token=${encode(apiToken)}"
            val body = try {
                httpGet(url)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: HttpTextTransportException) {
                throw MarketPriceProviderException(
                    "EODHD paper session calendar request failed",
                    retryable = failure.retryable,
                    cause = SecretRedaction.sanitizedCause(failure)
                )
            } catch (failure: Exception) {
                throw MarketPriceProviderException(
                    "EODHD paper session calendar request failed",
                    retryable = true,
                    cause = SecretRedaction.sanitizedCause(failure)
                )
            }
            val parsed = try {
                val data = JSONObject(body).getJSONObject("data")
                val timezone = data.getString("Timezone")
                ZoneId.of(timezone)
                val hours = data.getJSONObject("TradingHours")
                val open = parseTime(hours.getString("Open"), "Regular market open")
                val close = parseTime(hours.getString("Close"), "Regular market close")
                require(close > open) { "Regular market close must follow open" }
                val workingDays = hours.getString("WorkingDays")
                    .split(',')
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .toSet()
                require(workingDays.isNotEmpty() && workingDays.all { it in VALID_WEEKDAYS }) {
                    "EODHD working days are missing or invalid"
                }
                val holidays = data.optJSONObject("ExchangeHolidays") ?: JSONObject()
                ExchangeCalendar(timezone, open, close, workingDays, holidays)
            } catch (failure: Exception) {
                if (failure is MarketPriceProviderException) throw failure
                throw MarketPriceProviderException(
                    "EODHD returned an invalid exchange calendar: ${failure.message ?: "malformed payload"}",
                    retryable = false,
                    cause = failure
                )
            }
            cache[exchangeCode] = parsed
            parsed
        }
    }

    private fun parseTime(value: String, field: String): LocalTime = try {
        LocalTime.parse(value)
    } catch (failure: Exception) {
        throw MarketPriceProviderException("EODHD $field is invalid", retryable = false, cause = failure)
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    private data class ExchangeCalendar(
        val timezone: String,
        val regularOpen: LocalTime,
        val regularClose: LocalTime,
        val workingDays: Set<String>,
        val holidays: JSONObject
    )

    private companion object {
        const val US_EASTERN_ZONE = "America/New_York"
        val SUPPORTED_MICS = setOf("XNAS", "XNYS")
        val VALID_WEEKDAYS = setOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    }
}
