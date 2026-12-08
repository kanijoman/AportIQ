package com.aportiq.core.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BacktestDatasetPersistenceTest {
    private lateinit var db: PortfolioDatabase
    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(),
            PortfolioDatabase::class.java).allowMainThreadQueries().build()
    }
    @After fun tearDown() = db.close()

    @Test fun storesVersionedDatasetContentAndRejectsMutationOfExistingVersion() {
        runBlocking {
            val dao = db.backtestDatasetDao()
            val record = BacktestDatasetEntity("daily-us", "v1", "sha256:" + "a".repeat(64), "manifest-v1",
                "canonical-bars-v1", 10L)
            assertEquals(true, dao.appendImmutable(record))
            assertEquals(record, dao.get("daily-us", "v1"))
            assertEquals(false, dao.appendImmutable(record))
            try {
                dao.appendImmutable(record.copy(contentFingerprint = "sha256:" + "b".repeat(64)))
                throw AssertionError("Expected immutable version conflict")
            } catch (_: IllegalArgumentException) {
                // Expected: the same dataset version cannot be rewritten.
            }
        }
    }
}
