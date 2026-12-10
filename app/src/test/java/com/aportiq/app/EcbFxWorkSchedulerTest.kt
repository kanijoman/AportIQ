package com.aportiq.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35])
class EcbFxWorkSchedulerTest {
    private lateinit var context: Context
    private lateinit var workManager: WorkManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setMinimumLoggingLevel(android.util.Log.ERROR).build()
        )
        workManager = WorkManager.getInstance(context)
    }

    @After
    fun tearDown() {
        WorkManagerTestInitHelper.closeWorkDatabase()
    }

    @Test
    fun scheduleEnqueuesOneUniquePeriodicWorkAndIsIdempotent() = runBlocking {
        val scheduler = EcbFxWorkScheduler(workManager)

        scheduler.schedule()
        scheduler.schedule()

        val infos = workManager.getWorkInfosForUniqueWork(EcbFxWorkScheduler.UNIQUE_WORK_NAME).get()
        assertEquals(1, infos.size)
        assertEquals(WorkInfo.State.ENQUEUED, infos.single().state)
        assertTrue(infos.single().tags.contains(EcbFxWorkScheduler.WORK_TAG))
    }

    @Test
    fun syncWindowUsesUtcCalendarDatesAndIncludesSevenDays() {
        val window = EcbFxSyncWindow.forInstant(Instant.parse("2026-12-05T23:30:00Z"))

        assertEquals(LocalDate.parse("2026-11-28"), window.startDate)
        assertEquals(LocalDate.parse("2026-12-05"), window.endDate)
    }

    @Test
    fun syncWindowDoesNotDependOnDeviceLocalTimezone() {
        val window = EcbFxSyncWindow.forInstant(Instant.parse("2026-12-06T00:30:00Z"))

        assertEquals(LocalDate.parse("2026-11-29"), window.startDate)
        assertEquals(LocalDate.parse("2026-12-06"), window.endDate)
    }

    @Test
    fun syncWindowBackfillsFromTheEarliestLedgerEventRegression() {
        val window = EcbFxSyncWindow.forInstant(
            Instant.parse("2026-12-05T23:30:00Z"),
            earliestEventAt = Instant.parse("2026-10-15T09:00:00Z")
        )

        assertEquals(LocalDate.parse("2026-10-08"), window.startDate)
        assertEquals(LocalDate.parse("2026-12-05"), window.endDate)
    }

    @Test
    fun syncWindowKeepsTheDefaultLookbackForMissingOrSameDayEvents() {
        val now = Instant.parse("2026-12-05T23:30:00Z")

        listOf(null, Instant.parse("2026-12-05T10:00:00Z")).forEach { earliest ->
            assertEquals(LocalDate.parse("2026-11-28"), EcbFxSyncWindow.forInstant(now, earliest).startDate)
        }
    }

    @Test
    fun syncWindowBackfillIsCappedAtFiveYears() {
        val window = EcbFxSyncWindow.forInstant(
            Instant.parse("2026-12-05T23:30:00Z"),
            earliestEventAt = Instant.parse("2001-01-01T00:00:00Z")
        )

        assertEquals(LocalDate.parse("2026-12-05").minusDays(EcbFxSyncWindow.MAX_BACKFILL_DAYS), window.startDate)
    }
}
