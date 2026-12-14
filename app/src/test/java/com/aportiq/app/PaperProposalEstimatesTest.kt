package com.aportiq.app

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.data.FxObservationDatabase
import com.aportiq.core.data.FxObservationRepository
import com.aportiq.core.data.PaperOrderProposalEntity
import com.aportiq.core.domain.BrokerOrderRequest
import com.aportiq.core.domain.BrokerOrderSide
import com.aportiq.core.domain.BrokerOrderType
import com.aportiq.core.domain.BrokerTimeInForce
import com.aportiq.core.domain.FxObservation
import com.aportiq.core.domain.PaperExecutionPolicy
import com.aportiq.core.domain.MarketPriceObservation
import com.aportiq.core.domain.PaperMarketQuote
import com.aportiq.core.domain.PortfolioPerformanceSnapshot
import com.aportiq.core.domain.PositionExposureValue
import java.math.BigDecimal
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class PaperProposalEstimatesTestApplication : Application()

/** #300: pending proposals get their expected cost with the FX the valuation would use, or none when it is missing. */
@RunWith(RobolectricTestRunner::class)
@Config(application = PaperProposalEstimatesTestApplication::class)
class PaperProposalEstimatesTest {
    private val now = 1_796_702_400_000L
    private lateinit var fxDb: FxObservationDatabase
    private val policy = PaperExecutionPolicy(1L, BigDecimal.ZERO, BigDecimal("1"), BigDecimal("0.001"))
    private val quote = PaperMarketQuote(
        "ABC", "XNAS", "USD", BigDecimal("99"), BigDecimal("100"), BigDecimal("100"), BigDecimal("100"),
        now, true, now + 1L
    )

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        fxDb = Room.inMemoryDatabaseBuilder(context, FxObservationDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    @After fun tearDown() = fxDb.close()

    private fun proposal(
        id: String,
        status: String = "PENDING",
        listing: String = "listing-xnas",
        side: BrokerOrderSide = BrokerOrderSide.BUY
    ) =
        PaperOrderProposalEntity(
            id, "p1", "acc", "ABC", listing,
            PaperBrokerStateCodec.encodeRequestPayload(
                BrokerOrderRequest(
                    "c-$id", "acc", "ABC", side, BrokerOrderType.MARKET, BigDecimal("10"),
                    null, null, "USD", BrokerTimeInForce.GOOD_TIL_CANCELLED
                )
            ),
            status, now
        )

    private val valuation = PortfolioPerformanceSnapshot(
        baseCurrency = "EUR", valuationAtEpochMillis = now, fxSelectionPolicyVersion = "fx-1",
        cashValueBase = BigDecimal("9000"), marketValueBase = BigDecimal("1000"),
        totalEquityBase = BigDecimal("10000"), openCostBasisBase = BigDecimal("900"),
        realizedPnlBase = BigDecimal.ZERO, unrealizedPnlBase = BigDecimal("100"), feesBase = BigDecimal.ZERO,
        externalFlowsBase = BigDecimal("10000"), marketDataUsed = emptyList(), fxDataUsed = emptyList(),
        positionExposuresBase = listOf(PositionExposureValue("ABC", "listing-xnas", "USD", BigDecimal("1000")))
    )

    private fun estimates(
        valuationFor: PortfolioValuationSource = PortfolioValuationSource { _, _, _, _ -> valuation }
    ) =
        PaperProposalEstimates(
            FxObservationRepository(fxDb.fxObservationDao()), policy,
            quoteFor = { instrument, listing -> quote.takeIf { instrument == "ABC" && listing == "listing-xnas" } },
            valuationFor = valuationFor,
            nowEpochMillis = { now }
        )

    private suspend fun saveRate(rate: String) = FxObservationRepository(fxDb.fxObservationDao()).save(
        listOf(FxObservation(
                "EUR", "USD", BigDecimal(rate), now - 3_600_000L, "ECB", receivedAtEpochMillis = now - 3_600_000L
            ))
    )

    @Test fun estimatesOnlyPendingProposalsWithTheQuoteOfTheirListingAndTheValuationFx() = runBlocking {
        saveRate("1.25")
        val result = estimates().previews(
            "EUR", listOf(proposal("a"), proposal("b", status = "APPROVED"), proposal("c", listing = "listing-xnys"))
        ).estimates

        assertEquals(setOf("a"), result.keys)
        val estimate = requireNotNull(result["a"])
        assertEquals(0, BigDecimal("1000").compareTo(estimate.notional))
        assertEquals(0, BigDecimal("0.8").compareTo(estimate.fxRateToBase))
        assertEquals(0, BigDecimal("800.00").compareTo(estimate.notionalBase))
    }

    @Test fun withoutAnFxRateTheQuoteCurrencyEstimateStillAppears() = runBlocking {
        val estimate = requireNotNull(estimates().previews("EUR", listOf(proposal("a"))).estimates["a"])
        assertNull(estimate.fxRateToBase)
        assertNull(estimate.notionalBase)
        assertEquals(0, BigDecimal("1000").compareTo(estimate.notional))
    }

    @Test fun exposureImpactUsesThePendingEstimateAndTheValuationOfTheProposalsPortfolio() = runBlocking {
        saveRate("1.25")
        val previews = estimates().previews("EUR", listOf(proposal("a"), proposal("b", status = "APPROVED")))

        assertEquals(setOf("a"), previews.impacts.keys)
        val impact = requireNotNull(previews.impacts["a"])
        assertEquals(0, BigDecimal("1000").compareTo(impact.instrumentBefore))
        // 10 units at the 100 ask, 0.8 EUR per USD: +800.00.
        assertEquals(0, BigDecimal("1800.00").compareTo(impact.instrumentAfter))
    }

    @Test fun withoutAValuationOrWithoutFxThereIsNoExposureImpact() = runBlocking {
        saveRate("1.25")
        val proposals = listOf(proposal("a"))
        assertEquals(emptyMap<String, Any>(), estimates { _, _, _, _ -> null }.previews("EUR", proposals).impacts)
        assertEquals(emptyMap<String, Any>(), estimates().previews("GBP", proposals).impacts)
    }

    /** CodeRabbit #328: estimate and valuation must read one FX snapshot, or a sale removes a different value. */
    @Test fun aSaleIsValuedWithTheSameFxSnapshotAsTheValuationRegression() = runBlocking {
        saveRate("1.25")
        val seenFx = mutableListOf<List<FxObservation>>()
        val withPrice = valuation.copy(
            marketDataUsed = listOf(
                MarketPriceObservation("ABC", "USD", BigDecimal("100"), now, "EODHD", listingId = "listing-xnas")
            )
        )
        val service = estimates { _, _, fx, _ -> seenFx += fx; withPrice }
        val previews = service.previews("EUR", listOf(proposal("s", side = BrokerOrderSide.SELL)))

        assertEquals(1, seenFx.size)
        // 10 units × 100 USD × 0.8 = 800 EUR leave the 1000 held.
        assertEquals(0, BigDecimal("200.00").compareTo(requireNotNull(previews.impacts["s"]).instrumentAfter))
    }

    /** CodeRabbit #328: the share of equity follows the valuation of every refresh, e.g. after a deposit. */
    @Test fun eachRefreshUsesTheCurrentValuationRegression() = runBlocking {
        saveRate("1.25")
        var current = valuation
        val service = estimates { _, _, _, _ -> current }
        val proposals = listOf(proposal("a"))
        suspend fun shareBefore() = service.previews("EUR", proposals).impacts.getValue("a").instrumentFractionBefore
        assertEquals(0, BigDecimal("0.1000").compareTo(shareBefore()))

        current = valuation.copy(totalEquityBase = BigDecimal("20000"))
        assertEquals(0, BigDecimal("0.0500").compareTo(shareBefore()))
    }
}
