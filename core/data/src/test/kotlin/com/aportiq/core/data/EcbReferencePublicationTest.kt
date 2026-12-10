package com.aportiq.core.data

import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class EcbReferencePublicationTest {
    @Test
    fun referenceRatesAreObservedAtTheirPublicationTimeAt1600CentralEuropeanTimeRegression() {
        assertEquals(
            Instant.parse("2024-01-02T15:00:00Z").toEpochMilli(),
            EcbReferencePublication.observedAt(LocalDate.parse("2024-01-02"))
        )
        assertEquals(
            Instant.parse("2024-07-02T14:00:00Z").toEpochMilli(),
            EcbReferencePublication.observedAt(LocalDate.parse("2024-07-02"))
        )
    }
}
