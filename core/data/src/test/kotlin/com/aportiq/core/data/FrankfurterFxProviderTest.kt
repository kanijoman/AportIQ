package com.aportiq.core.data

import com.aportiq.core.domain.FxRateType
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.runBlocking

class FrankfurterFxProviderTest {
    private class FakeTransport(private val response: String) : FrankfurterFxTransport {
        var requestedUrl: String? = null
        override fun get(url: String): String {
            requestedUrl = url
            return response
        }
    }

    private val receivedAt = Instant.parse("2024-01-05T10:00:00Z").toEpochMilli()
    private val header = "date,base,quote,rate"

    @Test
    fun normalizesBlendedRatesAndPreservesSourceAndReceiptTime() {
        val transport = FakeTransport(
            "$header\n2024-01-02,EUR,USD,1.0912\n2024-01-03,EUR,GBP,0.8621"
        )
        val provider = FrankfurterFxProvider(transport) { receivedAt }

        val result = fetchRates(provider, 
            setOf("usd", "GBP"),
            LocalDate.parse("2024-01-01"),
            LocalDate.parse("2024-01-04")
        )

        assertEquals(2, result.size)
        val usd = result.single { it.quoteCurrency == "USD" }
        assertEquals("EUR", usd.baseCurrency)
        assertEquals("1.0912", usd.rate.toPlainString())
        assertEquals("FRANKFURTER_BLEND", usd.source)
        assertEquals(FxRateType.REFERENCE, usd.rateType)
        assertEquals(Instant.parse("2024-01-02T00:00:00Z").toEpochMilli(), usd.observedAtEpochMillis)
        assertEquals(receivedAt, usd.receivedAtEpochMillis)
        assertTrue(transport.requestedUrl!!.contains("/v2/rates.csv?"))
        assertTrue(transport.requestedUrl!!.contains("base=EUR"))
        assertTrue(transport.requestedUrl!!.contains("quotes=GBP%2CUSD") ||
            transport.requestedUrl!!.contains("quotes=GBP,USD"))
        assertFalse(transport.requestedUrl!!.contains("providers="))
    }

    @Test
    fun rejectsMalformedRowsWithoutReturningPartialObservations() {
        val transport = FakeTransport(
            "$header\n2024-01-02,EUR,USD,1.0912\n2024-01-03,EUR,GBP,not-a-rate"
        )
        val provider = FrankfurterFxProvider(transport) { receivedAt }

        try {
            fetchRates(provider, 
                setOf("USD", "GBP"),
                LocalDate.parse("2024-01-01"),
                LocalDate.parse("2024-01-04")
            )
            throw AssertionError("Expected malformed Frankfurter rate to fail")
        } catch (_: FrankfurterFxProviderException) {
            // The complete response is parsed before the caller can persist it.
        }
    }

    @Test
    fun rejectsUnrequestedCurrencyAndFutureObservation() {
        val unexpected = FrankfurterFxProvider(
            FakeTransport("$header\n2024-01-02,EUR,CHF,0.95")
        ) { receivedAt }
        try {
            fetchRates(unexpected, 
                setOf("USD"), LocalDate.parse("2024-01-01"), LocalDate.parse("2024-01-04")
            )
            throw AssertionError("Expected unrequested currency rejection")
        } catch (_: FrankfurterFxProviderException) {
            // Expected.
        }

        val future = FrankfurterFxProvider(
            FakeTransport("$header\n2024-01-06,EUR,USD,1.09")
        ) { receivedAt }
        try {
            fetchRates(future, 
                setOf("USD"), LocalDate.parse("2024-01-01"), LocalDate.parse("2024-01-07")
            )
            throw AssertionError("Expected future observation rejection")
        } catch (_: FrankfurterFxProviderException) {
            // Expected.
        }
    }



    @Test
    fun rejectsFrankfurterObservationsBeforeStartAndAfterEndOfRequestedWindow() {
        val start = LocalDate.parse("2024-01-02")
        val end = LocalDate.parse("2024-01-04")
        val beforeStart = FrankfurterFxProvider(
            FakeTransport("$header\n2024-01-01,EUR,USD,1.09")
        ) { receivedAt }
        val afterEnd = FrankfurterFxProvider(
            FakeTransport("$header\n2024-01-05,EUR,USD,1.09")
        ) { receivedAt }

        listOf(beforeStart, afterEnd).forEach { provider ->
            try {
                fetchRates(provider, setOf("USD"), start, end)
                throw AssertionError("Expected observation outside requested date window to fail")
            } catch (_: FrankfurterFxProviderException) {
                // Expected: the entire provider response must be rejected.
            }
        }
    }

    @Test
    fun acceptsFrankfurterObservationsOnBothRequestedDateWindowBoundaries() {
        val provider = FrankfurterFxProvider(
            FakeTransport(
                "$header\n2024-01-02,EUR,USD,1.09\n2024-01-04,EUR,GBP,0.86"
            )
        ) { receivedAt }

        val result = fetchRates(provider, 
            setOf("USD", "GBP"),
            LocalDate.parse("2024-01-02"),
            LocalDate.parse("2024-01-04")
        )

        assertEquals(2, result.size)
        assertTrue(result.any { it.observedAtEpochMillis == LocalDate.parse("2024-01-02").atStartOfDay().toInstant(java.time.ZoneOffset.UTC).toEpochMilli() })
        assertTrue(result.any { it.observedAtEpochMillis == LocalDate.parse("2024-01-04").atStartOfDay().toInstant(java.time.ZoneOffset.UTC).toEpochMilli() })
    }

    @Test
    fun validatesRequestBeforeCallingTransport() {
        val transport = FakeTransport(header)
        val provider = FrankfurterFxProvider(transport) { receivedAt }

        try {
            fetchRates(provider, 
                setOf("EUR"), LocalDate.parse("2024-01-01"), LocalDate.parse("2024-01-04")
            )
            throw AssertionError("Expected EUR base-currency rejection")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        assertEquals(null, transport.requestedUrl)
    }
}

class FallbackFxRateProviderTest {
    private val start = LocalDate.parse("2024-01-01")
    private val end = LocalDate.parse("2024-01-05")
    private val ecbObservation = com.aportiq.core.domain.FxObservation(
        baseCurrency = "EUR",
        quoteCurrency = "USD",
        rate = java.math.BigDecimal("1.09"),
        observedAtEpochMillis = Instant.parse("2024-01-02T00:00:00Z").toEpochMilli(),
        source = EcbFxProvider.SOURCE_ID,
        rateType = FxRateType.REFERENCE,
        receivedAtEpochMillis = Instant.parse("2024-01-03T10:00:00Z").toEpochMilli()
    )
    private val fallbackObservation = ecbObservation.copy(
        rate = java.math.BigDecimal("1.091"),
        source = FrankfurterFxProvider.SOURCE_ID
    )

    private class StubProvider(
        private val result: List<com.aportiq.core.domain.FxObservation> = emptyList(),
        private val failure: Throwable? = null
    ) : DailyFxRateProvider {
        var calls = 0
        override fun fetchDailyReferenceRates(
            currencies: Set<String>,
            startDate: LocalDate,
            endDate: LocalDate
        ): List<com.aportiq.core.domain.FxObservation> {
            calls++
            failure?.let { throw it }
            return result
        }
    }

    @Test
    fun usesEcbSnapshotWhenPrimaryReturnsObservations() {
        val primary = StubProvider(listOf(ecbObservation))
        val fallback = StubProvider(listOf(fallbackObservation))

        val result = FallbackFxRateProvider(primary, fallback)
            .fetchDailyReferenceRates(setOf("USD"), start, end)

        assertEquals(listOf(ecbObservation), result)
        assertEquals(1, primary.calls)
        assertEquals(0, fallback.calls)
    }

    @Test
    fun fallsBackAsAWholeSnapshotWhenPrimaryIsUnavailableOrEmpty() {
        val primary = StubProvider(failure = EcbFxProviderException("ECB unavailable", retryable = true))
        val fallback = StubProvider(listOf(fallbackObservation))

        val result = FallbackFxRateProvider(primary, fallback)
            .fetchDailyReferenceRates(setOf("USD"), start, end)

        assertEquals(listOf(fallbackObservation), result)
        assertEquals(1, primary.calls)
        assertEquals(1, fallback.calls)
    }

    @Test
    fun usesFallbackForAnEmptyPrimarySnapshot() {
        val primary = StubProvider()
        val fallback = StubProvider(listOf(fallbackObservation))

        val result = FallbackFxRateProvider(primary, fallback)
            .fetchDailyReferenceRates(setOf("USD"), start, end)

        assertEquals(listOf(fallbackObservation), result)
        assertEquals(1, fallback.calls)
    }

    @Test
    fun doesNotFallbackOnPermanentPrimaryFailure() {
        val failure = EcbFxProviderException("Invalid ECB payload", retryable = false)
        val primary = StubProvider(failure = failure)
        val fallback = StubProvider(listOf(fallbackObservation))

        try {
            FallbackFxRateProvider(primary, fallback)
                .fetchDailyReferenceRates(setOf("USD"), start, end)
            throw AssertionError("Expected permanent primary failure to propagate")
        } catch (error: EcbFxProviderException) {
            assertEquals(failure, error)
        }
        assertEquals(0, fallback.calls)
    }

    @Test
    fun doesNotMixPartialPrimarySnapshotWithFallbackSnapshot() {
        val primary = StubProvider(listOf(ecbObservation))
        val fallback = StubProvider(listOf(fallbackObservation))

        val result = FallbackFxRateProvider(primary, fallback)
            .fetchDailyReferenceRates(setOf("USD", "GBP"), start, end)

        assertTrue(result.all { it.source == EcbFxProvider.SOURCE_ID })
        assertEquals(0, fallback.calls)
    }

    @Test
    fun propagatesCancellationInsteadOfWrappingItAsProviderFailure() {
        val provider = FrankfurterFxProvider(
            FrankfurterFxTransport { throw CancellationException("cancelled") }
        )

        try {
            fetchRates(provider, 
                setOf("USD"),
                LocalDate.parse("2026-12-01"),
                LocalDate.parse("2026-12-02")
            )
            throw AssertionError("Expected coroutine cancellation to propagate")
        } catch (_: CancellationException) {
            // Cancellation is control flow and must not be reclassified as a provider failure.
        }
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
