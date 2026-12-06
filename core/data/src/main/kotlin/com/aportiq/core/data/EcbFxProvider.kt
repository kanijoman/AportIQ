package com.aportiq.core.data

import com.aportiq.core.domain.FxObservation
import com.aportiq.core.domain.FxRateType
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.time.ZoneOffset
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Minimal transport seam so provider parsing and normalization stay testable
 * without making network calls in unit tests.
 */
fun interface EcbFxTransport {
    fun get(url: String): String
}

class EcbFxProviderException(
    message: String,
    cause: Throwable? = null,
    val retryable: Boolean = false
) : IOException(message, cause)

class UrlConnectionEcbFxTransport(
    private val connectTimeoutMillis: Int = 10_000,
    private val readTimeoutMillis: Int = 30_000
) : EcbFxTransport {
    override fun get(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = connectTimeoutMillis
            connection.readTimeout = readTimeoutMillis
            connection.setRequestProperty("Accept", "text/csv")
            connection.setRequestProperty("User-Agent", "AportIQ/1.0 (personal portfolio analytics)")
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                throw EcbFxProviderException(
                    "ECB Data Portal returned HTTP $status: ${body.take(300)}",
                    retryable = status == 408 || status == 429 || status in 500..599
                )
            }
            return body
        } catch (error: EcbFxProviderException) {
            throw error
        } catch (error: Exception) {
            throw EcbFxProviderException("Unable to retrieve ECB reference FX data", error, retryable = true)
        } finally {
            connection.disconnect()
        }
    }
}

/**
 * ECB daily euro reference rates (EXR, D.<currency>.EUR.SP00.A).
 *
 * The ECB series expresses quote-currency units per EUR, so the normalized
 * observation is EUR -> currency. ECB is a reporting/reference source, never
 * an execution-price source. The adapter retrieves the currently published observation snapshot. Each sync
 * records the actual ingestion time, allowing the local store to preserve the
 * revisions AportIQ has actually observed without fabricating earlier availability.
 */
class EcbFxProvider(
    private val transport: EcbFxTransport = UrlConnectionEcbFxTransport(),
    private val nowEpochMillis: () -> Long = System::currentTimeMillis
) : DailyFxRateProvider {
    companion object {
        const val SOURCE_ID = "ECB_EXR"
        private const val BASE_URL = "https://data-api.ecb.europa.eu/service/data/EXR/"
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
        val normalizedCurrencies = currencies.map {
            it.trim().uppercase(Locale.ROOT).also { code ->
                require(code.matches(Regex("[A-Z]{3}"))) { "Invalid FX currency: $code" }
                require(code != "EUR") { "EUR is the ECB reference-rate base and must not be requested as a quote currency" }
            }
        }.toSortedSet()
        require(normalizedCurrencies.size == currencies.size) { "Duplicate currencies after normalization" }

        val seriesKey = "D.${normalizedCurrencies.joinToString("+")}.EUR.SP00.A"
        val url = BASE_URL + seriesKey +
            "?format=csvdata&startPeriod=$startDate&endPeriod=$endDate"
        val csv = transport.get(url)
        // Receipt time must be sampled after the response has arrived, not before
        // the request starts; otherwise network latency can leak data into an
        // earlier point-in-time valuation.
        val receivedAt = nowEpochMillis()
        require(receivedAt >= 0) { "Invalid ingestion timestamp" }
        return parseCsv(csv, receivedAt, normalizedCurrencies, startDate, endDate)
    }

    private fun parseCsv(
        csv: String,
        fallbackReceivedAt: Long,
        requestedCurrencies: Set<String>,
        startDate: LocalDate,
        endDate: LocalDate
    ): List<FxObservation> {
        val lines = csv.lineSequence().filter { it.isNotBlank() }.toList()
        if (lines.isEmpty()) return emptyList()
        val headers = parseCsvRow(lines.first()).map { it.trim().removePrefix("\uFEFF") }
        val required = listOf(
            "FREQ", "CURRENCY", "CURRENCY_DENOM", "EXR_TYPE", "EXR_SUFFIX",
            "TIME_PERIOD", "OBS_VALUE"
        )
        val missing = required.filterNot(headers::contains)
        if (missing.isNotEmpty()) {
            throw EcbFxProviderException("ECB CSV schema is missing columns: ${missing.joinToString()}")
        }
        val index = headers.withIndex().associate { it.value to it.index }
        val result = mutableListOf<FxObservation>()
        val revisions = mutableMapOf<Triple<String, Long, Long>, String>()

        lines.drop(1).forEachIndexed { rowIndex, line ->
            val cells = parseCsvRow(line)
            if (cells.size != headers.size) {
                throw EcbFxProviderException("Malformed ECB CSV row ${rowIndex + 2}: expected ${headers.size} columns, got ${cells.size}")
            }
            fun value(column: String): String = cells[index.getValue(column)].trim()
            if (value("FREQ") != "D" || value("CURRENCY_DENOM") != "EUR" ||
                value("EXR_TYPE") != "SP00" || value("EXR_SUFFIX") != "A"
            ) {
                throw EcbFxProviderException("Unexpected ECB series dimensions in row ${rowIndex + 2}")
            }
            val currency = value("CURRENCY")
            if (currency !in requestedCurrencies) {
                throw EcbFxProviderException("ECB returned an unrequested currency: $currency")
            }
            val period = try {
                LocalDate.parse(value("TIME_PERIOD"))
            } catch (error: DateTimeParseException) {
                throw EcbFxProviderException("Invalid ECB observation date in row ${rowIndex + 2}", error)
            }
            if (period < startDate || period > endDate) {
                throw EcbFxProviderException("ECB observation date $period is outside requested window [$startDate, $endDate]")
            }
            val rawRate = value("OBS_VALUE")
            if (rawRate.isEmpty()) return@forEachIndexed
            val rate = rawRate.toBigDecimalOrNull()
                ?: throw EcbFxProviderException("Invalid ECB rate in row ${rowIndex + 2}")
            if (rate.signum() <= 0) {
                throw EcbFxProviderException("ECB rate must be positive in row ${rowIndex + 2}")
            }
            val observedAt = period.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
            // The default ECB response contains the currently published value,
            // not the provider's full revision/deletion stream. Record when this
            // app actually observed it; never backdate or future-date availability.
            if (observedAt > fallbackReceivedAt) {
                throw EcbFxProviderException("ECB returned an observation dated after its ingestion time")
            }
            val receivedAt = fallbackReceivedAt
            val key = Triple(currency, observedAt, receivedAt)
            val previous = revisions.putIfAbsent(key, rate.toPlainString())
            if (previous != null && previous != rate.toPlainString()) {
                throw EcbFxProviderException("Conflicting ECB revisions share the same currency and timestamps")
            }
            if (previous == null) {
                result += FxObservation(
                    baseCurrency = "EUR",
                    quoteCurrency = currency,
                    rate = rate,
                    observedAtEpochMillis = observedAt,
                    source = SOURCE_ID,
                    rateType = FxRateType.REFERENCE,
                    receivedAtEpochMillis = receivedAt
                )
            }
        }
        return result.sortedWith(compareBy<FxObservation> { it.quoteCurrency }
            .thenBy { it.observedAtEpochMillis }
            .thenBy { it.receivedAtEpochMillis })
    }

    private fun parseCsvRow(line: String): List<String> {
        val cells = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var index = 0
        while (index < line.length) {
            val char = line[index]
            when {
                char == '"' && quoted && index + 1 < line.length && line[index + 1] == '"' -> {
                    cell.append('"')
                    index++
                }
                char == '"' -> quoted = !quoted
                char == ',' && !quoted -> {
                    cells += cell.toString()
                    cell.setLength(0)
                }
                else -> cell.append(char)
            }
            index++
        }
        if (quoted) throw EcbFxProviderException("Unterminated quoted field in ECB CSV")
        cells += cell.toString()
        return cells
    }
}

/**
 * Fetches and persists ECB reference rates. Call from a lifecycle/background
 * worker; the blocking HTTP exchange is dispatched to Dispatchers.IO.
 */
class EcbFxSync(
    private val provider: DailyFxRateProvider,
    private val repository: FxObservationRepository
) {
    suspend fun sync(
        currencies: Set<String>,
        startDate: LocalDate,
        endDate: LocalDate
    ): Int {
        val observations = withContext(Dispatchers.IO) {
            provider.fetchDailyReferenceRates(currencies, startDate, endDate)
        }
        repository.save(observations)
        return observations.size
    }
}
