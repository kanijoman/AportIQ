package com.aportiq.core.data

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.runBlocking

class EcbFxProviderBoundaryTest {
    private val header =
        "FREQ,CURRENCY,CURRENCY_DENOM,EXR_TYPE,EXR_SUFFIX,TIME_PERIOD,OBS_VALUE"

    private class RecordingTransport(private val response: String) : EcbFxTransport {
        var calls = 0
        override suspend fun get(url: String): String {
            calls++
            return response
        }
    }

    private fun provider(csv: String = header, transport: RecordingTransport = RecordingTransport(csv)) =
        EcbFxProvider(transport) { LocalDate.parse("2024-01-05").atStartOfDay()
            .toInstant(java.time.ZoneOffset.UTC).toEpochMilli() } to transport

    private fun fetch(provider: EcbFxProvider, currencies: Set<String> = setOf("USD")) =
        fetchRates(provider, 
            currencies,
            LocalDate.parse("2024-01-01"),
            LocalDate.parse("2024-01-05")
        )

    private fun assertProviderFailure(csv: String) {
        val (subject, transport) = provider(csv)
        try {
            fetch(subject)
            throw AssertionError("Expected malformed or invalid ECB response to be rejected")
        } catch (_: EcbFxProviderException) {
            assertEquals(1, transport.calls)
        }
    }

    @Test
    fun rejectsMissingRequiredCsvColumns() {
        assertProviderFailure("FREQ,CURRENCY,OBS_VALUE\nD,USD,1.2")
    }

    @Test
    fun rejectsRowsWithWrongColumnCount() {
        assertProviderFailure(
            "$header\nD,USD,EUR,SP00,A,2024-01-02"
        )
    }

    @Test
    fun rejectsInvalidObservationDateAndRate() {
        assertProviderFailure("$header\nD,USD,EUR,SP00,A,not-a-date,1.2")
        assertProviderFailure("$header\nD,USD,EUR,SP00,A,2024-01-02,not-a-number")
    }

    @Test
    fun rejectsZeroAndNegativeReferenceRates() {
        assertProviderFailure("$header\nD,USD,EUR,SP00,A,2024-01-02,0")
        assertProviderFailure("$header\nD,USD,EUR,SP00,A,2024-01-02,-0.1")
    }

    @Test
    fun rejectsUnterminatedQuotedCsvFields() {
        assertProviderFailure("$header\nD,USD,EUR,SP00,A,2024-01-02,\"1.2")
    }

    @Test
    fun rejectsConflictingDuplicateRowsForTheSameObservationAndReceiptTime() {
        assertProviderFailure(
            "$header\n" +
                "D,USD,EUR,SP00,A,2024-01-02,1.2\n" +
                "D,USD,EUR,SP00,A,2024-01-02,1.3"
        )
    }

    @Test
    fun deduplicatesIdenticalRowsWithinOneProviderSnapshot() {
        val csv = "$header\n" +
            "D,USD,EUR,SP00,A,2024-01-02,1.2\n" +
            "D,USD,EUR,SP00,A,2024-01-02,1.2"
        val (subject) = provider(csv)

        val observations = fetch(subject)

        assertEquals(1, observations.size)
        assertEquals("1.2", observations.single().rate.toPlainString())
    }

    @Test
    fun skipsRowsWithMissingObservationValues() {
        val (subject) = provider("$header\nD,USD,EUR,SP00,A,2024-01-02,")
        assertTrue(fetch(subject).isEmpty())
    }

    @Test
    fun rejectsInvalidRequestBeforeCallingTransport() {
        val (subject, transport) = provider()
        val invalidRequests = listOf(
            emptySet(),
            setOf("EUR"),
            setOf("US"),
            setOf("U\$D")
        )

        invalidRequests.forEach { currencies ->
            try {
                fetch(subject, currencies)
                throw AssertionError("Expected invalid currency request to be rejected: $currencies")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }
        assertEquals(0, transport.calls)
    }

    @Test
    fun rejectsDuplicateCurrenciesAfterNormalizationBeforeCallingTransport() {
        val (subject, transport) = provider()
        try {
            fetch(subject, setOf("usd", "USD"))
            throw AssertionError("Expected duplicate normalized currencies to be rejected")
        } catch (_: IllegalArgumentException) {
            assertEquals(0, transport.calls)
        }
    }

    @Test
    fun rejectsMoreThanTwentyFiveCurrenciesBeforeCallingTransport() {
        val currencies = (0..25).map { index ->
            "A" + ('A'.code + index / 26).toChar() + ('A'.code + index % 26).toChar()
        }.toSet()
        val (subject, transport) = provider()
        try {
            fetch(subject, currencies)
            throw AssertionError("Expected oversized currency request to be rejected")
        } catch (_: IllegalArgumentException) {
            assertEquals(0, transport.calls)
        }
    }

    @Test
    fun rejectsInvertedDateRangeBeforeCallingTransport() {
        val (subject, transport) = provider()
        try {
            fetchRates(subject, 
                setOf("USD"),
                LocalDate.parse("2024-01-06"),
                LocalDate.parse("2024-01-05")
            )
            throw AssertionError("Expected inverted date range to be rejected")
        } catch (_: IllegalArgumentException) {
            assertEquals(0, transport.calls)
        }
    }
    @Test
    fun trimsAndUppercasesRequestedCurrenciesBeforeBuildingSeriesKey() {
        val transport = RecordingTransport(
            "$header\nD,USD,EUR,SP00,A,2024-01-02,1.2"
        )
        val (subject) = provider(transport = transport)

        val observations = fetch(subject, setOf(" usd "))

        assertEquals(1, observations.size)
        assertEquals("USD", observations.single().quoteCurrency)
        assertEquals(1, transport.calls)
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
