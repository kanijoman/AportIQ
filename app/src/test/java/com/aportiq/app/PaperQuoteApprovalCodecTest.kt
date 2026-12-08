package com.aportiq.app

import com.aportiq.core.domain.PaperMarketQuote
import com.aportiq.core.domain.PaperExecutionPolicy
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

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

    private val policy = PaperExecutionPolicy(
        maxQuoteAgeMillis = 1_200_000L,
        slippageBps = BigDecimal("10"),
        fixedFee = BigDecimal("0.50"),
        proportionalFeeRate = BigDecimal("0.001")
    )

    @Test
    fun encodesDeterministicVersionedPayloadPreservingDecimalScaleAndSideTimes() {
        val first = PaperQuoteApprovalCodec.encode("listing-aapl", quote(), policy)
        val second = PaperQuoteApprovalCodec.encode("listing-aapl", quote(), policy)

        assertEquals(first, second)
        assertEquals(1, org.json.JSONObject(first).getInt("schemaVersion"))
        assertEquals("199.950", org.json.JSONObject(first).getString("bidPrice"))
        assertEquals("200.050", org.json.JSONObject(first).getString("askPrice"))
        assertEquals(1_000L, org.json.JSONObject(first).getLong("bidObservedAtEpochMillis"))
        assertEquals(1_200L, org.json.JSONObject(first).getLong("askObservedAtEpochMillis"))
    }

    @Test
    fun quoteEconomicsListingAndTimestampAreBoundIntoApprovalPayload() {
        val approved = PaperQuoteApprovalCodec.encode("listing-aapl", quote(), policy)
        assertNotEquals(approved, PaperQuoteApprovalCodec.encode("listing-aapl", quote().copy(bidPrice = BigDecimal("199.96")), policy))
        assertNotEquals(approved, PaperQuoteApprovalCodec.encode("listing-other", quote(), policy))
        assertNotEquals(approved, PaperQuoteApprovalCodec.encode("listing-aapl", quote().copy(askObservedAtEpochMillis = 1_300L), policy))
        assertNotEquals(
            approved,
            PaperQuoteApprovalCodec.encode("listing-aapl", quote(), policy.copy(slippageBps = BigDecimal("11")))
        )
    }

    @Test
    fun rejectsUnsupportedOrClosedQuoteForHumanApproval() {
        assertThrows(IllegalArgumentException::class.java) {
            PaperQuoteApprovalCodec.encode("listing-aapl", quote().copy(source = "UNSPECIFIED"), policy)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PaperQuoteApprovalCodec.encode("listing-aapl", quote().copy(sessionOpen = false), policy)
        }
    }
}
