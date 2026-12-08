package com.aportiq.core.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import android.content.Context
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

@RunWith(RobolectricTestRunner::class)
class BacktestExperimentPersistenceTest {
    private lateinit var database: PortfolioDatabase
    private lateinit var dao: BacktestExperimentDao

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            PortfolioDatabase::class.java
        ).allowMainThreadQueries().build()
        dao = database.backtestExperimentDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun record(
        id: String = "experiment-1",
        datasetFingerprint: String = "sha256:dataset-a",
        result: String = """{"endingCash":"900.00"}"""
    ) = BacktestExperimentEntity(
        experimentId = id,
        datasetId = "daily-us",
        datasetVersion = "v4",
        datasetFingerprint = datasetFingerprint,
        strategyId = "momentum",
        strategyVersion = "2",
        configurationFingerprint = "sha256:config-a",
        requestPayload = """{"from":1000,"to":2000}""",
        resultPayload = result,
        createdAtEpochMillis = 3_000L
    )

    @Test
    fun storesImmutableExperimentAndListsItByDatasetAndStrategy() = runBlocking {
        assertTrue(dao.appendImmutable(record()))
        assertEquals(listOf(record()), dao.listForDataset("daily-us", "v4"))
        assertEquals(listOf(record()), dao.listForStrategy("momentum", "2"))
        assertEquals(record(), dao.getById("experiment-1"))
    }

    @Test
    fun repeatedIdenticalAppendIsIdempotentButChangedPayloadIsRejected() = runBlocking {
        assertTrue(dao.appendImmutable(record()))
        assertFalse(dao.appendImmutable(record()))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { dao.appendImmutable(record(result = """{"endingCash":"1"}""")) }
        }
        assertEquals(1, dao.listForDataset("daily-us", "v4").size)
    }

    @Test
    fun rejectsReusingExperimentIdForAnotherDatasetFingerprint() = runBlocking {
        dao.appendImmutable(record())
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { dao.appendImmutable(record(datasetFingerprint = "sha256:changed")) }
        }
    }

    @Test
    fun rejectsBlankProvenanceAndPayload() = runBlocking {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { dao.appendImmutable(record().copy(datasetFingerprint = " ")) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { dao.appendImmutable(record().copy(resultPayload = "")) }
        }
    }
}
