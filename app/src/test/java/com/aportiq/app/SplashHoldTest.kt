package com.aportiq.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** #341: the brand splash stays for a short, fixed time and never longer, so the app is not delayed. */
class SplashHoldTest {
    @Test fun itKeepsTheSplashUntilTheMinimumTimeHasPassed() {
        val hold = SplashHold(minimumMillis = 800, startedAtMillis = 1_000)
        assertTrue(hold.shouldKeep(nowMillis = 1_000))
        assertTrue(hold.shouldKeep(nowMillis = 1_799))
        assertFalse(hold.shouldKeep(nowMillis = 1_800))
        assertFalse(hold.shouldKeep(nowMillis = 60_000))
    }

    @Test fun theDefaultHoldIsUnderASecond() {
        assertEquals(800L, SplashHold.DEFAULT_MINIMUM_MILLIS)
    }

    @Test fun aNegativeMinimumIsRefused() {
        val failure = assertThrows(IllegalArgumentException::class.java) { SplashHold(-1, 0) }
        assertEquals("The splash hold cannot be negative", failure.message)
    }
}
