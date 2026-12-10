package com.aportiq.core.domain

/** Why the engine refused a trade intent without aborting the run (state is left untouched). */
enum class BacktestRejectionReason { INSUFFICIENT_POSITION, INSUFFICIENT_CASH }

/** An intent that could not be executed as requested; it never consumed liquidity or changed cash. */
data class BacktestRejectedIntent(val intentId: String, val reason: BacktestRejectionReason)
