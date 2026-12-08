package com.aportiq.core.data

import com.aportiq.core.domain.CashExposureValue
import com.aportiq.core.domain.FxObservation
import com.aportiq.core.domain.FxRateType
import com.aportiq.core.domain.MarketPriceBasis
import com.aportiq.core.domain.MarketPriceObservation
import com.aportiq.core.domain.PortfolioPerformanceSnapshot
import com.aportiq.core.domain.PositionExposureValue
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Test

class PortfolioPerformanceSnapshotCodecTest {
    @Test
    fun roundTripsEveryValuationInputAndItsPointInTimeProvenance() {
        val snapshot = PortfolioPerformanceSnapshot(
            baseCurrency = "EUR",
            valuationAtEpochMillis = 1_796_702_400_000L,
            fxSelectionPolicyVersion = "fx-selection-v1",
            cashValueBase = BigDecimal("40.00"),
            marketValueBase = BigDecimal("80.00"),
            totalEquityBase = BigDecimal("120.00"),
            openCostBasisBase = BigDecimal("70.00"),
            realizedPnlBase = BigDecimal("3.25"),
            unrealizedPnlBase = BigDecimal("6.75"),
            feesBase = BigDecimal("1.10"),
            externalFlowsBase = BigDecimal("15.00"),
            marketDataUsed = listOf(
                MarketPriceObservation(
                    instrumentId = "instrument-1",
                    listingId = "listing-1",
                    currency = "USD",
                    price = BigDecimal("100.125"),
                    observedAtEpochMillis = 1_796_700_000_000L,
                    receivedAtEpochMillis = 1_796_700_100_000L,
                    source = "EODHD",
                    basis = MarketPriceBasis.RAW
                )
            ),
            fxDataUsed = listOf(
                FxObservation(
                    baseCurrency = "EUR",
                    quoteCurrency = "USD",
                    rate = BigDecimal("1.08"),
                    observedAtEpochMillis = 1_796_699_000_000L,
                    receivedAtEpochMillis = 1_796_699_100_000L,
                    source = "ECB_EXR",
                    rateType = FxRateType.REFERENCE
                )
            ),
            positionExposuresBase = listOf(
                PositionExposureValue("instrument-1", "listing-1", "USD", BigDecimal("80.00"))
            ),
            cashExposuresBase = listOf(CashExposureValue("EUR", BigDecimal("40.00")))
        )

        val encoded = PortfolioPerformanceSnapshotCodec.encode(snapshot)
        val decoded = PortfolioPerformanceSnapshotCodec.decode(encoded)

        assertEquals(snapshot, decoded)
        assertEquals(snapshot.marketDataUsed.single().receivedAtEpochMillis,
            decoded.marketDataUsed.single().receivedAtEpochMillis)
        assertEquals(snapshot.fxDataUsed.single().receivedAtEpochMillis,
            decoded.fxDataUsed.single().receivedAtEpochMillis)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnknownPayloadVersion() {
        PortfolioPerformanceSnapshotCodec.decode("APORTIQ-PERFORMANCE-V9")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsCorruptedPayload() {
        PortfolioPerformanceSnapshotCodec.decode("not-a-valid-snapshot")
    }
}
