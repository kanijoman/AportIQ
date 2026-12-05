package com.aportiq.core.data

import com.aportiq.core.domain.FxRateType
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EcbFxProviderTest {
    private class FakeTransport(private val response: String) : EcbFxTransport {
        var requestedUrl: String? = null
        override fun get(url: String): String {
            requestedUrl = url
            return response
        }
    }

    private val header =
        "KEY,FREQ,CURRENCY,CURRENCY_DENOM,EXR_TYPE,EXR_SUFFIX,TIME_PERIOD,OBS_VALUE,VALID_FROM"

    @Test
    fun normalizesEcbSeriesAndPreservesProviderRevisionTimestamps() {
        val csv = listOf(
            header,
            "D.USD.EUR.SP00.A,D,USD,EUR,SP00,A,2024-01-02,1.0912,2024-01-02T16:00:00+01:00",
            "D.USD.EUR.SP00.A,D,USD,EUR,SP00,A,2024-01-02,1.0913,2024-01-03T09:15:00Z",
            "D.GBP.EUR.SP00.A,D,GBP,EUR,SP00,A,2024-01-02,0.8621,2024-01-02T16:00:00+01:00"
        ).joinToString("\n")
        val transport = FakeTransport(csv)
        val provider = EcbFxProvider(transport) { Instant.parse("2024-01-04T10:00:00Z").toEpochMilli() }

        val result = provider.fetchDailyReferenceRates(
            setOf("usd", "GBP"),
            LocalDate.parse("2024-01-01"),
            LocalDate.parse("2024-01-05")
        )

        assertEquals(3, result.size)
        val usdRevisions = result.filter { it.quoteCurrency == "USD" }
        assertEquals(2, usdRevisions.size)
        assertEquals("EUR", usdRevisions.first().baseCurrency)
        assertEquals("ECB_EXR", usdRevisions.first().source)
        assertEquals(FxRateType.REFERENCE, usdRevisions.first().rateType)
        assertEquals("1.0912", usdRevisions.first().rate.toPlainString())
        assertEquals(
            Instant.parse("2024-01-02T15:00:00Z").toEpochMilli(),
            usdRevisions.first().receivedAtEpochMillis
        )
        assertEquals(
            Instant.parse("2024-01-03T09:15:00Z").toEpochMilli(),
            usdRevisions.last().receivedAtEpochMillis
        )
        assertTrue(transport.requestedUrl!!.contains("D.GBP+USD.EUR.SP00.A"))
        assertTrue(transport.requestedUrl!!.contains("includeHistory=true"))
        assertTrue(transport.requestedUrl!!.contains("format=csvdata"))
    }

    @Test
    fun fallsBackToActualIngestionTimeWhenProviderRevisionTimestampIsAbsent() {
        val csv = listOf(
            "FREQ,CURRENCY,CURRENCY_DENOM,EXR_TYPE,EXR_SUFFIX,TIME_PERIOD,OBS_VALUE",
            "D,JPY,EUR,SP00,A,2024-01-02,158.12"
        ).joinToString("\n")
        val receivedAt = Instant.parse("2024-01-03T10:00:00Z").toEpochMilli()
        val provider = EcbFxProvider(FakeTransport(csv)) { receivedAt }

        val observation = provider.fetchDailyReferenceRates(
            setOf("JPY"),
            LocalDate.parse("2024-01-02"),
            LocalDate.parse("2024-01-02")
        ).single()

        assertEquals(receivedAt, observation.receivedAtEpochMillis)
        assertEquals("158.12", observation.rate.toPlainString())
    }

    @Test
    fun returnsEmptyForHeaderOnlyResponse() {
        val provider = EcbFxProvider(FakeTransport(header)) { 1_800_000_000_000L }

        val result = provider.fetchDailyReferenceRates(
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
            provider.fetchDailyReferenceRates(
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
            provider.fetchDailyReferenceRates(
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
