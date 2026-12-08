package com.aportiq.app

import android.app.Application
import com.aportiq.core.domain.PaperMarketQuote
import com.aportiq.core.domain.PaperExecutionPolicy
import com.aportiq.core.data.PaperQuoteTarget
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class PaperQuoteApprovalCodecTest {
    private fun quote() = PaperMarketQuote(
        instrumentId = "instrument-aapl",
        marketId = "XNAS",
        currency = "USD",
        bidPrice = BigDecimal("199.950"),
        askPrice = BigDecimal("200.050"),
        bidAvailableQuantity = BigDecimal("120"),
        askAvailableQuantity = BigDecimal("80"),
        observedAtEpochMillis = 1_000L,
        sessionOpen = true,
        sessionClosesAtEpochMillis = 10_000L,
        bidObservedAtEpochMillis = 1_000L,
        askObservedAtEpochMillis = 1_200L,
        source = "EODHD_US_DELAYED"
    )

    private val target = PaperQuoteTarget(
        listingId = "listing-aapl",
        instrumentId = "instrument-aapl",
        mic = "XNAS",
        tradingCurrency = "USD",
        providerSymbol = "AAPL.US",
        providerExchange = "US",
        timezone = "America/New_York"
    )
    private val policy = PaperExecutionPolicy(
        maxQuoteAgeMillis = 1_200_000L,
        slippageBps = BigDecimal("10"),
        fixedFee = BigDecimal("0.50"),
        proportionalFeeRate = BigDecimal("0.001")
    )

    @Test
    fun encodesDeterministicVersionedPayloadPreservingDecimalScaleAndSideTimes() {
        val first = PaperQuoteApprovalCodec.encode(target, quote(), policy)
        val second = PaperQuoteApprovalCodec.encode(target, quote(), policy)

        assertEquals(first, second)
        assertEquals(1, org.json.JSONObject(first).getInt("schemaVersion"))
        assertEquals("199.950", org.json.JSONObject(first).getString("bidPrice"))
        assertEquals("200.050", org.json.JSONObject(first).getString("askPrice"))
        assertEquals(1_000L, org.json.JSONObject(first).getLong("bidObservedAtEpochMillis"))
        assertEquals(1_200L, org.json.JSONObject(first).getLong("askObservedAtEpochMillis"))
    }

    @Test
    fun quoteEconomicsListingAndTimestampAreBoundIntoApprovalPayload() {
        val approved = PaperQuoteApprovalCodec.encode(target, quote(), policy)
        assertNotEquals(approved, PaperQuoteApprovalCodec.encode(target, quote().copy(bidPrice = BigDecimal("199.96")), policy))
        assertNotEquals(approved, PaperQuoteApprovalCodec.encode(target.copy(listingId = "listing-other"), quote(), policy))
        assertNotEquals(approved, PaperQuoteApprovalCodec.encode(target.copy(providerSymbol = "AAPL.US2"), quote(), policy))
        assertNotEquals(approved, PaperQuoteApprovalCodec.encode(target, quote().copy(askObservedAtEpochMillis = 1_300L), policy))
        assertNotEquals(
            approved,
            PaperQuoteApprovalCodec.encode(target, quote(), policy.copy(slippageBps = BigDecimal("11")) )
        )
    }

    @Test
    fun verifiesOriginalCostPolicyBeforeProcessingRestingOrders() {
        val payload = PaperQuoteApprovalCodec.encode(target, quote(), policy)
        assertTrue(PaperQuoteApprovalCodec.matchesPolicy(payload, policy))
        assertFalse(PaperQuoteApprovalCodec.matchesPolicy(payload, policy.copy(fixedFee = BigDecimal("0.75"))))
    }

    @Test
    fun validatesPersistedProviderMappingBeforeProcessingRestingOrders() {
        val payload = PaperQuoteApprovalCodec.encode(target, quote(), policy)
        assertTrue(PaperQuoteApprovalCodec.matchesListingMapping(payload, target))
        assertFalse(PaperQuoteApprovalCodec.matchesListingMapping(payload, target.copy(providerSymbol = "AAPL.US2")))
        assertFalse(PaperQuoteApprovalCodec.matchesListingMapping(null, target))
    }

    @Test
    fun rejectsUnsupportedOrClosedQuoteForHumanApproval() {
        assertThrows(IllegalArgumentException::class.java) {
            PaperQuoteApprovalCodec.encode(target, quote().copy(source = "UNSPECIFIED"), policy)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PaperQuoteApprovalCodec.encode(target, quote().copy(sessionOpen = false), policy)
        }
    }
}
