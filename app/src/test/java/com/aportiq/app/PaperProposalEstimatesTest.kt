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
import com.aportiq.core.domain.PaperMarketQuote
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

    private fun proposal(id: String, status: String = "PENDING", listing: String = "listing-xnas") =
        PaperOrderProposalEntity(
            id, "p1", "acc", "ABC", listing,
            PaperBrokerStateCodec.encodeRequestPayload(
                BrokerOrderRequest(
                    "c-$id", "acc", "ABC", BrokerOrderSide.BUY, BrokerOrderType.MARKET, BigDecimal("10"),
                    null, null, "USD", BrokerTimeInForce.GOOD_TIL_CANCELLED
                )
            ),
            status, now
        )

    private fun estimates() = PaperProposalEstimates(
        FxObservationRepository(fxDb.fxObservationDao()), policy,
        quoteFor = { instrument, listing -> quote.takeIf { instrument == "ABC" && listing == "listing-xnas" } },
        nowEpochMillis = { now }
    )

    private suspend fun saveRate(rate: String) = FxObservationRepository(fxDb.fxObservationDao()).save(
        listOf(FxObservation(
                "EUR", "USD", BigDecimal(rate), now - 3_600_000L, "ECB", receivedAtEpochMillis = now - 3_600_000L
            ))
    )

    @Test fun estimatesOnlyPendingProposalsWithTheQuoteOfTheirListingAndTheValuationFx() = runBlocking {
        saveRate("1.25")
        val result = estimates().forPending(
            "EUR", listOf(proposal("a"), proposal("b", status = "APPROVED"), proposal("c", listing = "listing-xnys"))
        )

        assertEquals(setOf("a"), result.keys)
        val estimate = requireNotNull(result["a"])
        assertEquals(0, BigDecimal("1000").compareTo(estimate.notional))
        assertEquals(0, BigDecimal("0.8").compareTo(estimate.fxRateToBase))
        assertEquals(0, BigDecimal("800.00").compareTo(estimate.notionalBase))
    }

    @Test fun withoutAnFxRateTheQuoteCurrencyEstimateStillAppears() = runBlocking {
        val estimate = requireNotNull(estimates().forPending("EUR", listOf(proposal("a")))["a"])
        assertNull(estimate.fxRateToBase)
        assertNull(estimate.notionalBase)
        assertEquals(0, BigDecimal("1000").compareTo(estimate.notional))
    }
}
