package com.aportiq.app

/**
 * Keeps the system splash on screen for a short minimum (#341): on a warm start the app draws its first frame
 * almost at once and the splash was never seen. The time is measured from when the activity starts, so the hold
 * never adds to a slow start.
 */
class SplashHold(private val minimumMillis: Long, private val startedAtMillis: Long) {
    init {
        require(minimumMillis >= 0) { "The splash hold cannot be negative" }
    }

    fun shouldKeep(nowMillis: Long): Boolean = nowMillis - startedAtMillis < minimumMillis

    companion object {
        const val DEFAULT_MINIMUM_MILLIS = 800L
    }
}
