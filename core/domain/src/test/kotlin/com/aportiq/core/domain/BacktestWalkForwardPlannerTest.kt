package com.aportiq.core.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class BacktestWalkForwardPlannerTest {
    private val config = BacktestWalkForwardConfig(
        initialTrainingDurationMillis = 100L,
        validationDurationMillis = 20L,
        testDurationMillis = 10L,
        stepDurationMillis = 10L,
        embargoDurationMillis = 5L
    )

    @Test
    fun createsExpandingTrainingAndChronologicallySeparatedValidationAndTestWindows() {
        val folds = BacktestWalkForwardPlanner.plan(0L, 160L, config)

        assertEquals(3, folds.size)
        assertEquals(0, folds[0].foldIndex)
        assertEquals(0L, folds[0].training.startInclusive)
        assertEquals(100L, folds[0].training.endExclusive)
        assertEquals(105L, folds[0].validation.startInclusive)
        assertEquals(125L, folds[0].validation.endExclusive)
        assertEquals(130L, folds[0].test.startInclusive)
        assertEquals(140L, folds[0].test.endExclusive)

        assertEquals(0L, folds[1].training.startInclusive)
        assertEquals(110L, folds[1].training.endExclusive)
        assertEquals(115L, folds[1].validation.startInclusive)
        assertEquals(135L, folds[1].validation.endExclusive)
        assertEquals(140L, folds[1].test.startInclusive)
        assertEquals(150L, folds[1].test.endExclusive)
    }

    @Test
    fun advancesOutOfSampleWindowsWithoutOverlappingTestPeriods() {
        val folds = BacktestWalkForwardPlanner.plan(0L, 200L, config)

        assertTrue(folds.size >= 3)
        folds.zipWithNext().forEach { (first, second) ->
            assertTrue(first.test.endExclusive <= second.test.startInclusive)
            assertTrue(first.foldIndex < second.foldIndex)
        }
    }

    @Test
    fun doesNotEmitAnIncompleteFinalTestWindow() {
        val folds = BacktestWalkForwardPlanner.plan(0L, 139L, config)

        assertTrue(folds.isEmpty())
    }

    @Test
    fun returnsEveryCompleteFoldAndStopsAtTheRequestedExclusiveEnd() {
        val folds = BacktestWalkForwardPlanner.plan(0L, 160L, config)

        assertEquals(3, folds.size)
        assertEquals(160L, folds.last().test.endExclusive)
    }

    @Test
    fun rejectsInvalidRangeAndNonPositiveOrOverlappingTestStep() {
        assertThrows(IllegalArgumentException::class.java) {
            BacktestWalkForwardPlanner.plan(10L, 10L, config)
        }
        assertThrows(IllegalArgumentException::class.java) {
            BacktestWalkForwardPlanner.plan(20L, 10L, config)
        }
        assertThrows(IllegalArgumentException::class.java) {
            BacktestWalkForwardPlanner.plan(0L, 200L, config.copy(testDurationMillis = 0L))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BacktestWalkForwardPlanner.plan(0L, 200L, config.copy(stepDurationMillis = 9L))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BacktestWalkForwardPlanner.plan(0L, 200L, config.copy(embargoDurationMillis = -1L))
        }
    }
}
