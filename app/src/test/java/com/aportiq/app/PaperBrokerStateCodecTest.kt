package com.aportiq.app

import android.app.Application
import com.aportiq.core.domain.BrokerExecution
import com.aportiq.core.domain.BrokerOrder
import com.aportiq.core.domain.BrokerOrderRequest
import com.aportiq.core.domain.BrokerOrderSide
import com.aportiq.core.domain.BrokerOrderStatus
import com.aportiq.core.domain.BrokerOrderType
import com.aportiq.core.domain.BrokerTimeInForce
import com.aportiq.core.domain.PaperBrokerAccountStateSnapshot
import com.aportiq.core.domain.PaperBrokerPositionStateSnapshot
import com.aportiq.core.domain.PaperBrokerQuoteLiquiditySnapshot
import com.aportiq.core.domain.PaperBrokerRequestSnapshot
import com.aportiq.core.domain.PaperBrokerStateSnapshot
import java.math.BigDecimal
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class PaperBrokerStateCodecTest {
    @Test
    fun roundTripPreservesAllFinancialStateAndIdempotencyData() {
        val request = BrokerOrderRequest(
            clientOrderId = "client-1",
            accountId = "paper-1",
            instrumentId = "instrument-1",
            side = BrokerOrderSide.BUY,
            orderType = BrokerOrderType.LIMIT,
            quantity = BigDecimal("2.500"),
            limitPrice = BigDecimal("10.25"),
            currency = "EUR",
            timeInForce = BrokerTimeInForce.GOOD_TIL_CANCELLED
        )
        val order = BrokerOrder(
            brokerOrderId = "order-1",
            clientOrderId = "client-1",
            accountId = "paper-1",
            instrumentId = "instrument-1",
            side = BrokerOrderSide.BUY,
            orderType = BrokerOrderType.LIMIT,
            quantity = BigDecimal("2.500"),
            filledQuantity = BigDecimal("1.250"),
            limitPrice = BigDecimal("10.25"),
            stopPrice = null,
            currency = "EUR",
            timeInForce = BrokerTimeInForce.GOOD_TIL_CANCELLED,
            status = BrokerOrderStatus.PARTIALLY_FILLED,
            submittedAtEpochMillis = 100L,
            updatedAtEpochMillis = 120L
        )
        val execution = BrokerExecution(
            executionId = "fill-1",
            brokerOrderId = "order-1",
            accountId = "paper-1",
            instrumentId = "instrument-1",
            side = BrokerOrderSide.BUY,
            quantity = BigDecimal("1.250"),
            price = BigDecimal("10.20"),
            fee = BigDecimal("0.03"),
            currency = "EUR",
            executedAtEpochMillis = 115L
        )
        val snapshot = PaperBrokerStateSnapshot(
            schemaVersion = 1,
            accounts = listOf(
                PaperBrokerAccountStateSnapshot(
                    "paper-1", BigDecimal("974.72"),
                    listOf(PaperBrokerPositionStateSnapshot("instrument-1", BigDecimal("1.250"), BigDecimal("10.20")))
                )
            ),
            requests = listOf(PaperBrokerRequestSnapshot("paper-1", "client-1", request)),
            orders = listOf(order),
            executions = listOf(execution),
            orderSessionCloses = mapOf("order-1" to 900L),
            buyReservationPrices = mapOf("order-1" to BigDecimal("10.25")),
            latestQuoteTimestamps = mapOf("instrument-1" to 110L),
            quoteLiquidity = listOf(
                PaperBrokerQuoteLiquiditySnapshot(
                    "instrument-1", "XNAS", "EUR", 110L,
                    BigDecimal("4.5"), BigDecimal("3.25"),
                    bidObservedAtEpochMillis = 110L,
                    askObservedAtEpochMillis = 115L,
                    source = "EODHD_US_DELAYED",
                    bidPrice = BigDecimal("99.95"),
                    askPrice = BigDecimal("100.05"),
                    bidAvailableQuantity = BigDecimal("10"),
                    askAvailableQuantity = BigDecimal("12")
                )
            ),
            orderSequence = 4L,
            executionSequence = 2L,
            latestBidQuoteTimestamps = mapOf("instrument-1" to 110L),
            latestAskQuoteTimestamps = mapOf("instrument-1" to 115L)
        )

        val decoded = PaperBrokerStateCodec.decode(PaperBrokerStateCodec.encode(snapshot))

        assertEquals(snapshot, decoded)
        assertEquals(
            snapshot.orders.single(),
            PaperBrokerStateCodec.decodeOrderPayload(
                PaperBrokerStateCodec.encodeOrderPayload(snapshot.orders.single())
            )
        )
        assertEquals(
            snapshot.accounts.single().positions.single().quantity,
            decoded.accounts.single().positions.single().quantity
        )
        assertEquals(snapshot.requests.single().request, decoded.requests.single().request)
        assertEquals(snapshot.quoteLiquidity, decoded.quoteLiquidity)
    }

    @Test
    fun decodesLegacySnapshotWithoutPerSideQuoteTimestamps() {
        val snapshot = PaperBrokerStateSnapshot(
            schemaVersion = 1,
            accounts = emptyList(),
            requests = emptyList(),
            orders = emptyList(),
            executions = emptyList(),
            orderSessionCloses = emptyMap(),
            buyReservationPrices = emptyMap(),
            latestQuoteTimestamps = mapOf("instrument-1" to 110L),
            quoteLiquidity = listOf(
                PaperBrokerQuoteLiquiditySnapshot(
                    "instrument-1", "XNAS", "USD", 110L,
                    BigDecimal("4"), BigDecimal("5")
                )
            ),
            orderSequence = 0L,
            executionSequence = 0L
        )
        val legacyPayload = JSONObject(PaperBrokerStateCodec.encode(snapshot)).apply {
            remove("latestBidQuoteTimestamps")
            remove("latestAskQuoteTimestamps")
            getJSONArray("quoteLiquidity").getJSONObject(0).apply {
                remove("bidObservedAtEpochMillis")
                remove("askObservedAtEpochMillis")
                remove("source")
            }
        }.toString()

        val decoded = PaperBrokerStateCodec.decode(legacyPayload)

        assertEquals(110L, decoded.quoteLiquidity.single().bidObservedAtEpochMillis)
        assertEquals(110L, decoded.quoteLiquidity.single().askObservedAtEpochMillis)
        assertEquals("UNSPECIFIED", decoded.quoteLiquidity.single().source)
        assertEquals(null, decoded.quoteLiquidity.single().bidPrice)
        assertEquals(null, decoded.quoteLiquidity.single().askAvailableQuantity)
        assertEquals(emptyMap<String, Long>(), decoded.latestBidQuoteTimestamps)
        assertEquals(emptyMap<String, Long>(), decoded.latestAskQuoteTimestamps)
    }

    @Test
    fun rejectsUnsupportedSchemaAndMalformedPayload() {
        assertThrows(IllegalArgumentException::class.java) {
            PaperBrokerStateCodec.decode("""{"schemaVersion":99}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PaperBrokerStateCodec.decode("not-json")
        }
    }
}
