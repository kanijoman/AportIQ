package com.aportiq.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** #293: the kill switch is an append-only log; its latest entry decides, and every change stays auditable. */
@RunWith(RobolectricTestRunner::class)
class KillSwitchRepositoryTest {
    private lateinit var db: PortfolioDatabase
    private lateinit var repository: KillSwitchRepository

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, PortfolioDatabase::class.java).allowMainThreadQueries().build()
        repository = KillSwitchRepository(db.killSwitchDao())
    }

    @After fun tearDown() = db.close()

    @Test fun neverSetMeansInactive() = runBlocking<Unit> {
        assertFalse(repository.isActive())
    }

    @Test fun theLatestChangeDecidesEvenWithTheSameTimestamp() = runBlocking<Unit> {
        repository.set(active = true, changedAtEpochMillis = 10L, note = "Volatilidad")
        assertTrue(repository.isActive())
        repository.set(active = false, changedAtEpochMillis = 10L, note = "Revisado")
        assertFalse(repository.isActive())

        val history = repository.history()
        assertEquals(listOf(true, false), history.map { it.active })
        assertEquals(listOf("Volatilidad", "Revisado"), history.map { it.note })
    }

    @Test fun aNegativeTimestampIsNotRecorded() = runBlocking<Unit> {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.set(active = true, changedAtEpochMillis = -1L, note = null) }
        }
        assertTrue(repository.history().isEmpty())
    }
}
