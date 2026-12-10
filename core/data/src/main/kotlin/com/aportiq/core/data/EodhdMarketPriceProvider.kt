package com.aportiq.core.data

import com.aportiq.core.domain.MarketPriceBasis
import com.aportiq.core.domain.MarketPriceObservation
import com.aportiq.core.domain.MarketSessionOverride
import java.math.BigDecimal
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

/**
 * EODHD daily-bar adapter. EOD observations are timestamped at the exchange's
 * regular-session close (or a published early close), not at local midnight.
 * The provider's exchange-details v2 calendar is authoritative for the close
 * time; the listing timezone is checked against it before mapping any prices.
 */
class EodhdMarketPriceProvider(
    private val apiToken: String,
    private val httpGet: suspend (String) -> String = { url ->
        UrlConnectionTextHttpClient(
            connectTimeoutMillis = 10_000,
            readTimeoutMillis = 20_000,
            userAgent = "AportIQ/0.1",
            acceptHeader = "application/json"
        ).get(url)
    },
    private val nowEpochMillis: () -> Long = System::currentTimeMillis,
    private val sessionOverrideLookup: suspend (String, LocalDate) -> MarketSessionOverride? = { _, _ -> null }
) : MarketPriceDataProvider {
    override val sourceId: String = "EODHD"

    init {
        require(apiToken.isNotBlank()) { "EODHD API token is required" }
    }

    override suspend fun fetch(request: MarketPriceSyncRequest): List<MarketPriceObservation> {
        val observations = mutableListOf<MarketPriceObservation>()
        val exchangeDetailsByCode = mutableMapOf<String, ExchangeDetails>()

        request.targets.sortedBy { it.listingId }.forEach { target ->
            if (target.providerId != sourceId) {
                throw MarketPriceProviderException(
                    "Listing ${target.listingId} is mapped to ${target.providerId}, not $sourceId",
                    retryable = false
                )
            }
            val exchangeCode = target.providerExchange?.takeIf { it.isNotBlank() }
                ?: throw MarketPriceProviderException(
                    "EODHD exchange code is missing for listing ${target.listingId}",
                    retryable = false
                )
            val zone = try {
                ZoneId.of(target.timezone)
            } catch (failure: Exception) {
                throw MarketPriceProviderException(
                    "Invalid listing timezone for ${target.listingId}",
                    retryable = false,
                    cause = failure
                )
            }
            val fromDate = Instant.ofEpochMilli(request.fromEpochMillis).atZone(zone).toLocalDate()
            val toDate = Instant.ofEpochMilli(request.toEpochMillis).atZone(zone).toLocalDate()
            val eodUrl = buildUrl(
                "/api/eod/${pathSegment(target.providerSymbol)}",
                listOf(
                    "api_token" to apiToken,
                    "from" to fromDate.toString(),
                    "to" to toDate.toString(),
                    "period" to "d",
                    "fmt" to "json"
                )
            )
            val eodBody = getProviderBody(eodUrl, "EOD history")
            val receivedAt = nowEpochMillis()
            if (receivedAt < 0L) {
                throw MarketPriceProviderException("Current timestamp is invalid", retryable = false)
            }
            val bars = parseDailyBars(eodBody)
            if (bars.isEmpty()) return@forEach

            val exchange = exchangeDetailsByCode[exchangeCode] ?: run {
                val detailsUrl = buildUrl(
                    "/api/v2/exchange-details/${pathSegment(exchangeCode)}",
                    listOf("api_token" to apiToken)
                )
                parseExchangeDetails(getProviderBody(detailsUrl, "exchange details")).also {
                    exchangeDetailsByCode[exchangeCode] = it
                }
            }
            if (exchange.timezone != target.timezone) {
                throw MarketPriceProviderException(
                    "Listing timezone ${target.timezone} does not match EODHD exchange timezone ${exchange.timezone} for $exchangeCode",
                    retryable = false
                )
            }

            bars.forEach { bar ->
                // Overrides are keyed by MIC in every path (paper uses the same key), never by the EODHD code.
                val override = sessionOverrideLookup(target.mic, bar.sessionDate)
                if (override != null &&
                    (override.exchangeCode != target.mic || override.sessionDate != bar.sessionDate)
                ) {
                    throw MarketPriceProviderException(
                        "Market session override does not match market ${target.mic} and session ${bar.sessionDate}",
                        retryable = false
                    )
                }
                // An official operator bulletin overrides EODHD's normal calendar,
                // including a conflicting scheduled holiday/early-close entry.
                val closeTime = if (override == null) {
                    exchange.closeTimeFor(bar.sessionDate)
                } else {
                    when (override.type) {
                        com.aportiq.core.domain.MarketSessionOverrideType.FULL_CLOSURE -> null
                        com.aportiq.core.domain.MarketSessionOverrideType.EARLY_CLOSE,
                        com.aportiq.core.domain.MarketSessionOverrideType.SUSPENSION ->
                            override.finalCloseTimeLocal
                    }
                } ?: return@forEach
                val observedAt = bar.sessionDate.atTime(closeTime)
                    .atZone(zone)
                    .toInstant()
                    .toEpochMilli()

                // The EOD API can return the current date while its bar is still
                // being updated. Never publish a close timestamp in the future.
                if (observedAt > receivedAt) return@forEach
                if (observedAt !in request.fromEpochMillis..request.toEpochMillis) return@forEach

                observations += MarketPriceObservation(
                    instrumentId = target.instrumentId,
                    listingId = target.listingId,
                    currency = target.tradingCurrency,
                    price = bar.close,
                    observedAtEpochMillis = observedAt,
                    source = sourceId,
                    basis = MarketPriceBasis.RAW,
                    receivedAtEpochMillis = receivedAt,
                    volume = bar.volume
                )
            }
        }
        return observations
    }

    private suspend fun getProviderBody(url: String, operation: String): String =
        try {
            httpGet(url)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: HttpTextTransportException) {
            throw MarketPriceProviderException(
                "EODHD $operation request failed",
                retryable = failure.retryable
            )
        } catch (failure: Exception) {
            throw MarketPriceProviderException(
                "EODHD $operation request failed",
                retryable = true,
                cause = SecretRedaction.sanitizedCause(failure)
            )
        }

    private fun parseDailyBars(body: String): List<DailyBar> = parsePermanently {
        val rows = JSONArray(body)
        buildList {
            val dates = mutableSetOf<LocalDate>()
            for (index in 0 until rows.length()) {
                val row = rows.getJSONObject(index)
                val sessionDate = LocalDate.parse(row.getString("date"))
                require(dates.add(sessionDate)) { "Duplicate EODHD session date: $sessionDate" }
                val closeValue = row.get("close")
                require(closeValue is Number || closeValue is String) {
                    "EODHD close must be a number"
                }
                val close = BigDecimal(closeValue.toString())
                require(close.signum() > 0) { "EODHD close must be positive" }
                add(DailyBar(sessionDate, close, parseVolume(row)))
            }
        }
    }

    private fun parseExchangeDetails(body: String): ExchangeDetails = parsePermanently {
        val root = JSONObject(body)
        val data = root.getJSONObject("data")
        val timezone = data.getString("Timezone")
        ZoneId.of(timezone)
        val tradingHours = data.getJSONObject("TradingHours")
        val regularClose = LocalTime.parse(tradingHours.getString("Close"))
        val holidays = data.optJSONObject("ExchangeHolidays")
        ExchangeDetails(timezone, regularClose, holidays)
    }

    private fun <T> parsePermanently(block: () -> T): T = try {
        block()
    } catch (failure: MarketPriceProviderException) {
        throw failure
    } catch (failure: Exception) {
        throw MarketPriceProviderException(
            "EODHD returned an invalid response: ${failure.message ?: "malformed payload"}",
            retryable = false,
            cause = failure
        )
    }

    private fun buildUrl(path: String, query: List<Pair<String, String>>): String {
        val encoded = query.joinToString("&") { (key, value) ->
            "${key}=${URLEncoder.encode(value, StandardCharsets.UTF_8.name())}"
        }
        return "https://eodhd.com$path?$encoded"
    }

    private fun pathSegment(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")

    /** Absent or null volume is unknown (null); anything else must be a non-negative number. */
    private fun parseVolume(row: JSONObject): BigDecimal? {
        if (!row.has("volume") || row.isNull("volume")) return null
        val value = row.get("volume")
        require(value is Number || value is String) { "EODHD volume must be a number" }
        return BigDecimal(value.toString()).also { require(it.signum() >= 0) { "EODHD volume cannot be negative" } }
    }

    private data class DailyBar(val sessionDate: LocalDate, val close: BigDecimal, val volume: BigDecimal?)

    private inner class ExchangeDetails(
        val timezone: String,
        private val regularClose: LocalTime,
        private val holidays: JSONObject?
    ) {
        fun closeTimeFor(date: LocalDate): LocalTime? {
            val holiday = holidays?.optJSONObject(date.toString()) ?: return regularClose
            return when (holiday.optString("Type")) {
                "Official" -> null
                "EarlyClose" -> parsePermanently {
                    LocalTime.parse(holiday.getString("EarlyClose"))
                }
                else -> regularClose
            }
        }
    }
}
