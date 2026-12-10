package com.aportiq.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.domain.AportIqRiskPolicy
import com.aportiq.core.domain.RiskProfile
import com.aportiq.core.domain.RiskProfileStatus
import java.math.BigDecimal
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** #286: risk profiles are persisted as immutable versions and resolve to a snapshot of the shipped policy. */
@RunWith(RobolectricTestRunner::class)
class RiskProfileRepositoryTest {
    private lateinit var db: PortfolioDatabase
    private lateinit var repository: RiskProfileRepository

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, PortfolioDatabase::class.java).allowMainThreadQueries().build()
        repository = RiskProfileRepository(db.riskProfileDao())
        runBlocking {
            db.portfolioDao().insertPortfolio(PortfolioEntity("p1", "Cartera", "EUR", 1L))
            db.portfolioDao().insertPortfolio(PortfolioEntity("p2", "Otra", "EUR", 1L))
        }
    }

    @After fun tearDown() = db.close()

    @Test fun eachSaveIsANewImmutableVersionAndTheLatestActiveOneResolves() = runBlocking<Unit> {
        val first = repository.save(profile(maxRiskPerTradePct = "0.01"), recordedAtEpochMillis = 10L)
        val second = repository.save(profile(maxRiskPerTradePct = "0.015"), recordedAtEpochMillis = 20L)

        assertEquals(1, first.version)
        assertEquals(2, second.version)
        assertEquals(listOf(1, 2), repository.versions("portfolio-p1").map { it.version })
        val snapshot = repository.snapshotFor("p1", strategyId = null, evaluatedAtEpochMillis = 30L)
        assertEquals(2, snapshot.profileVersion)
        assertEquals(0, BigDecimal("0.015").compareTo(snapshot.profile.maxRiskPerTradePct))
        assertEquals(AportIqRiskPolicy.guardrails, snapshot.guardrails)
        assertEquals(AportIqRiskPolicy.marketQuality, snapshot.marketQualityGuardrails)
    }

    @Test fun disablingTheProfileBlocksInsteadOfFallingBackToAnOlderActiveVersion() = runBlocking<Unit> {
        repository.save(profile(), recordedAtEpochMillis = 10L)
        repository.save(profile(status = RiskProfileStatus.DISABLED), recordedAtEpochMillis = 20L)

        val failure = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.snapshotFor("p1", strategyId = null, evaluatedAtEpochMillis = 30L) }
        }
        assertEquals("Only ACTIVE risk profiles can be validated for activation", failure.message)
    }

    /** Regression (CodeRabbit on #295): an evaluation uses the limits in force at its instant, not later ones. */
    @Test fun anEvaluationUsesTheVersionRecordedByItsInstantNotALaterOne() = runBlocking<Unit> {
        repository.save(profile(maxRiskPerTradePct = "0.01"), recordedAtEpochMillis = 10L)
        repository.save(profile(maxRiskPerTradePct = "0.015"), recordedAtEpochMillis = 20L)

        val snapshot = repository.snapshotFor("p1", strategyId = null, evaluatedAtEpochMillis = 15L)

        assertEquals(1, snapshot.profileVersion)
        assertEquals(0, BigDecimal("0.01").compareTo(snapshot.profile.maxRiskPerTradePct))
        val beforeAny = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.snapshotFor("p1", strategyId = null, evaluatedAtEpochMillis = 5L) }
        }
        assertEquals("No risk profile matches the requested portfolio and strategy", beforeAny.message)
    }

    /**
     * Regression (CodeRabbit on #295): a disabled strategy profile blocks that strategy instead of letting the
     * portfolio's general profile apply.
     */
    @Test fun aDisabledStrategyProfileBlocksInsteadOfFallingBackToThePortfolioProfile() = runBlocking<Unit> {
        repository.save(profile(), recordedAtEpochMillis = 10L)
        repository.save(
            profile(status = RiskProfileStatus.DISABLED).copy(profileId = "strategy-s1", strategyId = "s1"),
            recordedAtEpochMillis = 10L
        )

        val failure = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.snapshotFor("p1", strategyId = "s1", evaluatedAtEpochMillis = 30L) }
        }
        assertEquals("Only ACTIVE risk profiles can be validated for activation", failure.message)
    }

    @Test fun anActiveProfileLooserThanTheShippedCeilingsIsNotSaved() = runBlocking<Unit> {
        val looser = profile(maxRiskPerTradePct = "0.05")
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.save(looser, 10L) } }
        assertTrue(repository.versions("portfolio-p1").isEmpty())
    }

    @Test fun withoutAProfileForThePortfolioNothingResolves() = runBlocking<Unit> {
        repository.save(profile(portfolioId = "p2"), recordedAtEpochMillis = 10L)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.snapshotFor("p1", strategyId = null, evaluatedAtEpochMillis = 30L) }
        }
    }

    private fun profile(
        portfolioId: String = "p1",
        status: RiskProfileStatus = RiskProfileStatus.ACTIVE,
        maxRiskPerTradePct: String = "0.01"
    ) = RiskProfile(
        profileId = "portfolio-$portfolioId", version = 0, status = status, portfolioId = portfolioId,
        strategyId = null, baseCurrency = "EUR", maxRiskPerTradePct = BigDecimal(maxRiskPerTradePct),
        maxOrderExposurePct = BigDecimal("0.10"), maxInstrumentExposurePct = BigDecimal("0.20"),
        maxPortfolioExposurePct = BigDecimal("0.90"), maxDailyLossPct = BigDecimal("0.03"),
        maxDrawdownPct = BigDecimal("0.20"), maxDataAgeMillis = 3 * 86_400_000L,
        maxPriceDeviationBps = BigDecimal("50"), maxOrdersPerWindow = 5,
        orderWindowMillis = AportIqRiskPolicy.guardrails.orderWindowMillis,
        profitTargetPct = null, profitTargetNetOfCosts = true
    )
}
