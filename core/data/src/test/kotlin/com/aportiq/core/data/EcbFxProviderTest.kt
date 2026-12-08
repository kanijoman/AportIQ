package com.aportiq.core.data

import com.aportiq.core.domain.FxRateType
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.runBlocking

class EcbFxProviderTest {
    private class FakeTransport(
        private val response: String,
        private val onGet: (() -> Unit)? = null
    ) : EcbFxTransport {
        var requestedUrl: String? = null
        override suspend fun get(url: String): String {
            requestedUrl = url
            onGet?.invoke()
            return response
        }
    }

    private val header =
        "KEY,FREQ,CURRENCY,CURRENCY_DENOM,EXR_TYPE,EXR_SUFFIX,TIME_PERIOD,OBS_VALUE,VALID_FROM"

    @Test
    fun normalizesCurrentEcbSnapshotAndUsesActualIngestionTimestamp() {
        val csv = listOf(
            "KEY,FREQ,CURRENCY,CURRENCY_DENOM,EXR_TYPE,EXR_SUFFIX,TIME_PERIOD,OBS_VALUE",
            "D.USD.EUR.SP00.A,D,USD,EUR,SP00,A,2024-01-02,1.0912",
            "D.GBP.EUR.SP00.A,D,GBP,EUR,SP00,A,2024-01-02,0.8621"
        ).joinToString("\n")
        val transport = FakeTransport(csv)
        val receivedAt = Instant.parse("2024-01-04T10:00:00Z").toEpochMilli()
        val provider = EcbFxProvider(transport) { receivedAt }

        val result = fetchRates(provider, 
            setOf("usd", "GBP"),
            LocalDate.parse("2024-01-01"),
            LocalDate.parse("2024-01-05")
        )

        assertEquals(2, result.size)
        val usd = result.single { it.quoteCurrency == "USD" }
        assertEquals("EUR", usd.baseCurrency)
        assertEquals("ECB_EXR", usd.source)
        assertEquals(FxRateType.REFERENCE, usd.rateType)
        assertEquals("1.0912", usd.rate.toPlainString())
        assertEquals(receivedAt, usd.receivedAtEpochMillis)
        assertTrue(transport.requestedUrl!!.contains("D.GBP+USD.EUR.SP00.A"))
        assertTrue(transport.requestedUrl!!.contains("format=csvdata"))
        assertTrue(!transport.requestedUrl!!.contains("includeHistory"))
    }

    @Test
    fun samplesReceiptTimestampAfterHttpResponseArrives() {
        val csv = listOf(
            "FREQ,CURRENCY,CURRENCY_DENOM,EXR_TYPE,EXR_SUFFIX,TIME_PERIOD,OBS_VALUE",
            "D,USD,EUR,SP00,A,2024-01-02,1.0912"
        ).joinToString("\n")
        val beforeRequest = Instant.parse("2024-01-03T10:00:00Z").toEpochMilli()
        val afterResponse = Instant.parse("2024-01-03T10:00:05Z").toEpochMilli()
        var clock = beforeRequest
        val transport = FakeTransport(csv) { clock = afterResponse }
        val provider = EcbFxProvider(transport) { clock }

        val observation = fetchRates(provider, 
            setOf("USD"),
            LocalDate.parse("2024-01-02"),
            LocalDate.parse("2024-01-02")
        ).single()

        assertEquals(afterResponse, observation.receivedAtEpochMillis)
    }

    @Test
    fun repeatedSyncsPreserveOnlyRevisionsActuallyObservedByTheApp() {
        val firstCsv = listOf(
            "FREQ,CURRENCY,CURRENCY_DENOM,EXR_TYPE,EXR_SUFFIX,TIME_PERIOD,OBS_VALUE",
            "D,USD,EUR,SP00,A,2024-01-02,1.0912"
        ).joinToString("\n")
        val secondCsv = firstCsv.replace("1.0912", "1.0913")
        val firstReceivedAt = Instant.parse("2024-01-03T10:00:00Z").toEpochMilli()
        val secondReceivedAt = Instant.parse("2024-01-04T10:00:00Z").toEpochMilli()

        val first = fetchRates(
            EcbFxProvider(FakeTransport(firstCsv)) { firstReceivedAt },
            setOf("USD"),
            LocalDate.parse("2024-01-02"),
            LocalDate.parse("2024-01-02")
        ).single()
        val second = fetchRates(
            EcbFxProvider(FakeTransport(secondCsv)) { secondReceivedAt },
            setOf("USD"),
            LocalDate.parse("2024-01-02"),
            LocalDate.parse("2024-01-02")
        ).single()

        assertEquals("1.0912", first.rate.toPlainString())
        assertEquals("1.0913", second.rate.toPlainString())
        assertEquals(firstReceivedAt, first.receivedAtEpochMillis)
        assertEquals(secondReceivedAt, second.receivedAtEpochMillis)
        assertTrue(second.receivedAtEpochMillis > first.receivedAtEpochMillis)
    }

    @Test
    fun recordsActualIngestionTimeWhenResponseHasNoRevisionMetadata() {
        val csv = listOf(
            "FREQ,CURRENCY,CURRENCY_DENOM,EXR_TYPE,EXR_SUFFIX,TIME_PERIOD,OBS_VALUE",
            "D,JPY,EUR,SP00,A,2024-01-02,158.12"
        ).joinToString("\n")
        val receivedAt = Instant.parse("2024-01-03T10:00:00Z").toEpochMilli()
        val provider = EcbFxProvider(FakeTransport(csv)) { receivedAt }

        val observation = fetchRates(provider, 
            setOf("JPY"),
            LocalDate.parse("2024-01-02"),
            LocalDate.parse("2024-01-02")
        ).single()

        assertEquals(receivedAt, observation.receivedAtEpochMillis)
        assertEquals("158.12", observation.rate.toPlainString())
    }

    @Test
    fun rejectsObservationDatedAfterActualIngestionTime() {
        val csv = listOf(
            "FREQ,CURRENCY,CURRENCY_DENOM,EXR_TYPE,EXR_SUFFIX,TIME_PERIOD,OBS_VALUE",
            "D,USD,EUR,SP00,A,2024-01-04,1.0912"
        ).joinToString("\n")
        val receivedAt = Instant.parse("2024-01-03T10:00:00Z").toEpochMilli()
        val provider = EcbFxProvider(FakeTransport(csv)) { receivedAt }

        try {
            fetchRates(provider, 
                setOf("USD"),
                LocalDate.parse("2024-01-04"),
                LocalDate.parse("2024-01-04")
            )
            throw AssertionError("Expected future observation rejection")
        } catch (_: EcbFxProviderException) {
            // Expected: do not fabricate a future receipt timestamp.
        }
    }

    @Test
    fun returnsEmptyForHeaderOnlyResponse() {
        val provider = EcbFxProvider(FakeTransport(header)) { 1_800_000_000_000L }

        val result = fetchRates(provider, 
            setOf("USD"),
            LocalDate.parse("2024-01-01"),
            LocalDate.parse("2024-01-02")
        )

        assertTrue(result.isEmpty())
    }

    @Test
    fun rejectsUnexpectedSeriesDimensionsAndCurrencies() {
        val unexpected = listOf(
            header,
            "D.CHF.EUR.SP00.A,D,CHF,EUR,SP00,A,2024-01-02,0.95,2024-01-02T16:00:00Z"
        ).joinToString("\n")
        val provider = EcbFxProvider(FakeTransport(unexpected)) { 1_800_000_000_000L }

        try {
            fetchRates(provider, 
                setOf("USD"),
                LocalDate.parse("2024-01-01"),
                LocalDate.parse("2024-01-02")
            )
            throw AssertionError("Expected unrequested currency rejection")
        } catch (_: EcbFxProviderException) {
            // Expected: do not silently accept a mismatched series.
        }
    }

    @Test
    fun validatesRequestBeforeCallingTransport() {
        val transport = FakeTransport(header)
        val provider = EcbFxProvider(transport)

        try {
            fetchRates(provider, 
                setOf("EUR"),
                LocalDate.parse("2024-01-01"),
                LocalDate.parse("2024-01-02")
            )
            throw AssertionError("Expected EUR base-currency rejection")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        assertEquals(null, transport.requestedUrl)
    }
}


private fun fetchRates(
    provider: DailyFxRateProvider,
    currencies: Set<String>,
    startDate: LocalDate,
    endDate: LocalDate
) = runBlocking {
    provider.fetchDailyReferenceRates(currencies, startDate, endDate)
}
