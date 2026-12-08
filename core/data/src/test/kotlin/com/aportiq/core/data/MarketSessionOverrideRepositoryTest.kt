package com.aportiq.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.domain.MarketSessionOverride
import com.aportiq.core.domain.MarketSessionOverrideType
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MarketSessionOverrideRepositoryTest {
    private lateinit var database: MarketPriceObservationDatabase
    private lateinit var repository: MarketSessionOverrideRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            MarketPriceObservationDatabase::class.java
        ).allowMainThreadQueries().build()
        repository = MarketSessionOverrideRepository(database.marketSessionOverrideDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun recordsOfficialSessionExceptionsAppendOnlyAndReturnsLatestAnnouncement() = runBlocking {
        val date = LocalDate.parse("2026-12-04")
        val scheduled = override(
            id = "scheduled-early-close",
            type = MarketSessionOverrideType.EARLY_CLOSE,
            close = LocalTime.parse("12:30:00"),
            announced = 1_000L,
            recorded = 1_100L
        )
        val extraordinary = override(
            id = "government-decree-early-close",
            type = MarketSessionOverrideType.EARLY_CLOSE,
            close = LocalTime.parse("11:15:00"),
            announced = 2_000L,
            recorded = 2_100L
        )

        repository.record(scheduled)
        repository.record(extraordinary)

        assertEquals(extraordinary, repository.findLatest("LSE", date))
        assertEquals(scheduled, repository.findLatest("LSE", date.minusDays(1)).let { null })
    }

    @Test
    fun returnsNullWhenNoOfficialOverrideExists() = runBlocking {
        assertNull(repository.findLatest("LSE", LocalDate.parse("2026-12-04")))
    }

    private fun override(
        id: String,
        type: MarketSessionOverrideType,
        close: LocalTime?,
        announced: Long,
        recorded: Long
    ) = MarketSessionOverride(
        id = id,
        exchangeCode = "LSE",
        sessionDate = LocalDate.parse("2026-12-04"),
        type = type,
        finalCloseTimeLocal = close,
        operatorBulletinUrl = "https://www.londonstockexchange.com/announcements/$id",
        governmentDecreeUrl = "https://www.gov.uk/market-hours/$id",
        announcedAtEpochMillis = announced,
        recordedAtEpochMillis = recorded
    )
}
