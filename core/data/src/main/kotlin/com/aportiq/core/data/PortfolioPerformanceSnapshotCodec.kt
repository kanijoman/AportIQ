package com.aportiq.core.data

import com.aportiq.core.domain.PortfolioPerformanceSnapshot

/** Versioned, lossless persistence codec for a complete valuation's inputs. */
object PortfolioPerformanceSnapshotCodec {
    fun encode(snapshot: PortfolioPerformanceSnapshot): String =
        throw UnsupportedOperationException("Complete performance snapshot codec is not implemented")

    fun decode(payload: String): PortfolioPerformanceSnapshot =
        throw UnsupportedOperationException("Complete performance snapshot codec is not implemented")
}
