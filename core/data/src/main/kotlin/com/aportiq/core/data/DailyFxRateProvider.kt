package com.aportiq.core.data

import com.aportiq.core.domain.FxObservation
import com.aportiq.core.domain.FxRateType
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

/** Common contract for daily reference-rate providers. */
interface DailyFxRateProvider {
    fun fetchDailyReferenceRates(
        currencies: Set<String>,
        startDate: LocalDate,
        endDate: LocalDate
    ): List<FxObservation>
}

fun interface FrankfurterFxTransport {
    fun get(url: String): String
}

class FrankfurterFxProviderException(
    message: String,
    cause: Throwable? = null,
    val retryable: Boolean = false
) : IOException(message, cause)

class UrlConnectionFrankfurterFxTransport(
    private val connectTimeoutMillis: Int = 10_000,
    private val readTimeoutMillis: Int = 30_000
) : FrankfurterFxTransport {
    override fun get(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = connectTimeoutMillis
            connection.readTimeout = readTimeoutMillis
            connection.setRequestProperty("Accept", "text/csv")
            connection.setRequestProperty("User-Agent", "AportIQ/1.0")
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                throw FrankfurterFxProviderException(
                    "Frankfurter returned HTTP $status: ${body.take(300)}",
                    retryable = status == 408 || status == 429 || status in 500..599
                )
            }
            return body
        } catch (error: FrankfurterFxProviderException) {
            throw error
        } catch (error: Exception) {
            throw FrankfurterFxProviderException("Unable to retrieve Frankfurter FX data", error, retryable = true)
        } finally {
            connection.disconnect()
        }
    }
}

/**
 * Frankfurter's blended daily reference rates. The service may aggregate
 * multiple central-bank sources; the stable source ID deliberately identifies
 * the blended feed rather than claiming a single central-bank provenance.
 */
class FrankfurterFxProvider(
    private val transport: FrankfurterFxTransport = UrlConnectionFrankfurterFxTransport(),
    private val nowEpochMillis: () -> Long = System::currentTimeMillis
) : DailyFxRateProvider {
    companion object {
        const val SOURCE_ID = "FRANKFURTER_BLEND"
        private const val BASE_URL = "https://api.frankfurter.dev/v2/rates.csv"
        private const val MAX_CURRENCIES_PER_REQUEST = 25
    }

    override fun fetchDailyReferenceRates(
        currencies: Set<String>,
        startDate: LocalDate,
        endDate: LocalDate
    ): List<FxObservation> {
        require(currencies.isNotEmpty()) { "At least one quote currency is required" }
        require(currencies.size <= MAX_CURRENCIES_PER_REQUEST) {
            "Request at most $MAX_CURRENCIES_PER_REQUEST currencies at a time"
        }
        require(startDate <= endDate) { "FX start date must not be after end date" }
        val normalized = currencies.map {
            it.trim().uppercase(Locale.ROOT).also { code ->
                require(code.matches(Regex("[A-Z]{3}"))) { "Invalid FX currency: $code" }
                require(code != "EUR") { "EUR is the base currency and cannot be requested as a quote" }
            }
        }.toSortedSet()
        require(normalized.size == currencies.size) { "Duplicate currencies after normalization" }

        val url = "$BASE_URL?base=EUR&quotes=${normalized.joinToString(",")}&from=$startDate&to=$endDate"
        val csv = try {
            transport.get(url)
        } catch (error: FrankfurterFxProviderException) {
            throw error
        } catch (error: Exception) {
            throw FrankfurterFxProviderException("Frankfurter request failed", error, retryable = true)
        }
        val receivedAt = nowEpochMillis()
        if (receivedAt < 0) throw FrankfurterFxProviderException("Invalid ingestion timestamp")
        return parseCsv(csv, normalized, receivedAt, startDate, endDate)
    }

    private fun parseCsv(
        csv: String,
        requested: Set<String>,
        receivedAt: Long,
        startDate: LocalDate,
        endDate: LocalDate
    ): List<FxObservation> {
        val lines = csv.lineSequence().filter { it.isNotBlank() }.toList()
        if (lines.isEmpty()) throw FrankfurterFxProviderException("Frankfurter returned an empty CSV")
        val headers = lines.first().split(',').map { it.trim().removePrefix("\uFEFF") }
        val required = listOf("date", "base", "quote", "rate")
        if (headers != required) {
            throw FrankfurterFxProviderException("Unexpected Frankfurter CSV schema: ${headers.joinToString()}")
        }
        val result = mutableListOf<FxObservation>()
        lines.drop(1).forEachIndexed { index, line ->
            val cells = line.split(',')
            if (cells.size != 4) {
                throw FrankfurterFxProviderException("Malformed Frankfurter CSV row ${index + 2}")
            }
            val date = try { LocalDate.parse(cells[0].trim()) } catch (error: Exception) {
                throw FrankfurterFxProviderException("Invalid Frankfurter observation date", error)
            }
            if (date < startDate || date > endDate) {
                throw FrankfurterFxProviderException("Frankfurter observation date $date is outside requested window [$startDate, $endDate]")
            }
            val base = cells[1].trim().uppercase(Locale.ROOT)
            val quote = cells[2].trim().uppercase(Locale.ROOT)
            if (base != "EUR" || quote !in requested) {
                throw FrankfurterFxProviderException("Frankfurter returned an unexpected currency pair: $base/$quote")
            }
            val rate = cells[3].trim().toBigDecimalOrNull()
                ?: throw FrankfurterFxProviderException("Invalid Frankfurter rate in row ${index + 2}")
            if (rate.signum() <= 0) throw FrankfurterFxProviderException("Frankfurter rate must be positive")
            val observedAt = date.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
            if (observedAt > receivedAt) {
                throw FrankfurterFxProviderException("Frankfurter returned a future observation")
            }
            result += FxObservation(
                baseCurrency = base,
                quoteCurrency = quote,
                rate = rate,
                observedAtEpochMillis = observedAt,
                source = SOURCE_ID,
                rateType = FxRateType.REFERENCE,
                receivedAtEpochMillis = receivedAt
            )
        }
        return result.sortedWith(compareBy<FxObservation> { it.quoteCurrency }.thenBy { it.observedAtEpochMillis })
    }
}

/**
 * Uses one complete provider snapshot. Empty primary data or a transient
 * primary failure selects the fallback snapshot; permanent failures propagate.
 * Snapshots are never merged, avoiding mixed-source partial valuations.
 */
class FallbackFxRateProvider(
    private val primary: DailyFxRateProvider,
    private val fallback: DailyFxRateProvider
) : DailyFxRateProvider {
    override fun fetchDailyReferenceRates(
        currencies: Set<String>,
        startDate: LocalDate,
        endDate: LocalDate
    ): List<FxObservation> {
        val primaryResult = try {
            primary.fetchDailyReferenceRates(currencies, startDate, endDate)
        } catch (error: EcbFxProviderException) {
            if (!error.retryable) throw error
            return fallback.fetchDailyReferenceRates(currencies, startDate, endDate)
        } catch (error: FrankfurterFxProviderException) {
            if (!error.retryable) throw error
            return fallback.fetchDailyReferenceRates(currencies, startDate, endDate)
        } catch (error: IOException) {
            return fallback.fetchDailyReferenceRates(currencies, startDate, endDate)
        }
        return primaryResult.ifEmpty {
            fallback.fetchDailyReferenceRates(currencies, startDate, endDate)
        }
    }
}
