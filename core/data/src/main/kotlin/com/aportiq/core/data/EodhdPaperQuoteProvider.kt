package com.aportiq.core.data

import com.aportiq.core.domain.PaperMarketQuote
import java.math.BigDecimal
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

data class PaperQuoteTarget(
    val listingId: String,
    val instrumentId: String,
    val mic: String,
    val tradingCurrency: String,
    val providerSymbol: String,
    val providerExchange: String,
    val timezone: String
)

data class PaperQuoteSessionWindow(
    val opensAtEpochMillis: Long,
    val closesAtEpochMillis: Long
)

/**
 * EODHD Live v2 delayed quote adapter. The endpoint currently exposes bid/ask
 * prices, sizes and independent event timestamps for US-listed stocks/ETFs.
 * It deliberately supports only XNAS/XNYS until other venues have an equally
 * explicit bid/ask contract. The caller must supply an authoritative session
 * window; this adapter never guesses exchange hours or holidays.
 */
class EodhdPaperQuoteProvider(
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
    private val sessionWindowLookup: suspend (PaperQuoteTarget, LocalDate) -> PaperQuoteSessionWindow?,
    private val maxQuoteAgeMillis: Long = 20L * 60L * 1_000L
) {
    init {
        require(apiToken.isNotBlank()) { "EODHD API token is required" }
        require(maxQuoteAgeMillis > 0L) { "Maximum quote age must be positive" }
    }

    suspend fun fetch(target: PaperQuoteTarget): PaperMarketQuote? {
        require(target.listingId.isNotBlank() && target.instrumentId.isNotBlank()) {
            "Listing and instrument identity are required"
        }
        require(target.providerSymbol.isNotBlank() && target.providerExchange == "US") {
            "Only verified EODHD US quote mappings are supported"
        }
        require(target.mic in SUPPORTED_MICS) {
            "EODHD delayed bid/ask quotes are not enabled for MIC ${target.mic}"
        }
        require(target.tradingCurrency == "USD" && target.timezone == US_EASTERN_ZONE) {
            "EODHD US quote mapping must use USD and America/New_York"
        }

        val now = nowEpochMillis()
        if (now < 0L) throw permanent("Current timestamp is invalid")
        val sessionDate = try {
            Instant.ofEpochMilli(now).atZone(ZoneId.of(target.timezone)).toLocalDate()
        } catch (failure: Exception) {
            throw permanent("Invalid listing timezone", failure)
        }
        val session = sessionWindowLookup(target, sessionDate)
            ?: throw permanent("No authoritative market session window is available")
        if (session.opensAtEpochMillis < 0L || session.closesAtEpochMillis <= session.opensAtEpochMillis) {
            throw permanent("Market session window is invalid")
        }

        val url = "https://eodhd.com/api/us-quote-delayed?s=${encode(target.providerSymbol)}&api_token=${encode(apiToken)}"
        val body = try {
            httpGet(url)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: HttpTextTransportException) {
            throw MarketPriceProviderException(
                "EODHD delayed quote request failed",
                retryable = failure.retryable,
                cause = SecretRedaction.sanitizedCause(failure)
            )
        } catch (failure: Exception) {
            throw MarketPriceProviderException(
                "EODHD delayed quote request failed",
                retryable = true,
                cause = SecretRedaction.sanitizedCause(failure)
            )
        }

        return try {
            val root = JSONObject(body)
            val data = root.optJSONObject("data") ?: run {
                val unresolved = root.optJSONArray("data")
                if (unresolved != null && unresolved.length() == 0) return null
                throw IllegalArgumentException("Quote response has no data object")
            }
            val quote = data.optJSONObject(target.providerSymbol) ?: return null
            require(quote.getString("symbol") == target.providerSymbol) { "Quote symbol does not match the requested mapping" }
            require(quote.getString("exchange") == target.mic) { "Quote MIC does not match the selected listing" }
            require(quote.getString("currency") == target.tradingCurrency) { "Quote currency does not match the selected listing" }

            val bidPrice = quote.decimal("bidPrice")
            val askPrice = quote.decimal("askPrice")
            val bidSize = quote.decimal("bidSize")
            val askSize = quote.decimal("askSize")
            val bidTime = quote.getLong("bidTime")
            val askTime = quote.getLong("askTime")
            val snapshotTime = Math.multiplyExact(quote.getLong("timestamp"), 1_000L)

            require(bidPrice.signum() > 0 && askPrice.signum() > 0 && bidPrice <= askPrice) {
                "Bid/ask prices are missing, non-positive or crossed"
            }
            require(bidSize.signum() > 0 && askSize.signum() > 0) {
                "Bid/ask displayed sizes must be positive"
            }
            require(bidTime > 0L && askTime > 0L && snapshotTime > 0L) {
                "Quote timestamps are required"
            }
            require(bidTime <= now && askTime <= now && snapshotTime <= now) {
                "Quote timestamps cannot be in the future"
            }
            require(now - bidTime <= maxQuoteAgeMillis && now - askTime <= maxQuoteAgeMillis &&
                now - snapshotTime <= maxQuoteAgeMillis
            ) {
                "Bid, ask or quote snapshot is stale"
            }
            require(bidTime >= session.opensAtEpochMillis && askTime >= session.opensAtEpochMillis &&
                bidTime <= session.closesAtEpochMillis && askTime <= session.closesAtEpochMillis
            ) {
                "Bid or ask event is outside the resolved regular session"
            }

            PaperMarketQuote(
                instrumentId = target.instrumentId,
                marketId = target.mic,
                currency = target.tradingCurrency,
                bidPrice = bidPrice,
                askPrice = askPrice,
                bidAvailableQuantity = bidSize,
                askAvailableQuantity = askSize,
                observedAtEpochMillis = minOf(bidTime, askTime),
                sessionOpen = now >= session.opensAtEpochMillis && now < session.closesAtEpochMillis,
                sessionClosesAtEpochMillis = session.closesAtEpochMillis
            )
        } catch (failure: MarketPriceProviderException) {
            throw failure
        } catch (failure: Exception) {
            throw permanent("EODHD returned an invalid delayed quote: ${failure.message ?: "malformed payload"}", failure)
        }
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    private fun permanent(message: String, cause: Throwable? = null) =
        MarketPriceProviderException(message, retryable = false, cause = cause)

    private fun JSONObject.decimal(key: String): BigDecimal {
        val value = get(key)
        require(value is Number || value is String) { "Quote field $key must be numeric" }
        return BigDecimal(value.toString())
    }

    private companion object {
        val SUPPORTED_MICS = setOf("XNAS", "XNYS")
        const val US_EASTERN_ZONE = "America/New_York"
    }
}
