package com.aportiq.core.data

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * The ECB publishes the euro foreign exchange reference rates around 16:00 CET/CEST each
 * working day; Frankfurter republishes the same rates. A rate dated D therefore did not exist
 * before that instant, so it is observed then and never at 00:00 UTC (which would claim
 * knowledge hours before publication).
 */
object EcbReferencePublication {
    private val publicationZone: ZoneId = ZoneId.of("Europe/Berlin")
    private val publicationTime: LocalTime = LocalTime.of(16, 0)

    fun observedAt(date: LocalDate): Long =
        date.atTime(publicationTime).atZone(publicationZone).toInstant().toEpochMilli()
}
