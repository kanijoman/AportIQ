package com.aportiq.core.domain

/** One change of the global kill switch (#293). While the latest change is active, no proposal is approved. */
data class KillSwitchChange(
    val active: Boolean,
    val changedAtEpochMillis: Long,
    val note: String?
)
