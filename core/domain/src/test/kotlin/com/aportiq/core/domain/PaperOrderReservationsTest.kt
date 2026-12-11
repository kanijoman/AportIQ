package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Test
import org.junit.Assert.assertEquals

class PaperOrderReservationsTest {
    private val policy = PaperExecutionPolicy(
        maxQuoteAgeMillis = 1L, slippageBps = BigDecimal.ZERO,
        fixedFee = BigDecimal("1"), proportionalFeeRate = BigDecimal("0.01")
    )

    private fun order(
        id: String,
        instrument: String = "inst-a",
        side: BrokerOrderSide = BrokerOrderSide.BUY,
        quantity: String = "10",
        filled: String = "0",
        limit: String? = "10",
        currency: String = "EUR",
        status: BrokerOrderStatus = BrokerOrderStatus.ACCEPTED,
        account: String = "acc"
    ) = BrokerOrder(
        brokerOrderId = id, clientOrderId = "c-$id", accountId = account, instrumentId = instrument,
        side = side, orderType = BrokerOrderType.LIMIT, quantity = BigDecimal(quantity),
        filledQuantity = BigDecimal(filled), limitPrice = limit?.let(::BigDecimal), stopPrice = null,
        currency = currency, timeInForce = BrokerTimeInForce.GOOD_TIL_CANCELLED, status = status,
        submittedAtEpochMillis = 0L, updatedAtEpochMillis = 0L
    )

    private fun cash(vararg orders: BrokerOrder, currency: String = "EUR", excluding: String? = null) =
        PaperOrderReservations.buyCash(orders.toList(), policy, currency, excluding)

    @Test
    fun reservesRemainingNotionalPlusFeeOfOpenBuysOnAnyInstrument() {
        val total = cash(order("1", instrument = "a"), order("2", instrument = "b", quantity = "20", filled = "10"))
        // (10*10 + 1 + 1) + (10*10 + 1 + 1) = 204
        assertEquals(0, BigDecimal("204").compareTo(total))
    }

    @Test
    fun ignoresClosedSellOtherCurrencyAndExcludedOrders() {
        val total = cash(
            order("1", status = BrokerOrderStatus.FILLED),
            order("2", status = BrokerOrderStatus.CANCELLED),
            order("3", side = BrokerOrderSide.SELL),
            order("4", currency = "USD"),
            order("5"),
            excluding = "5"
        )
        assertEquals(0, BigDecimal.ZERO.compareTo(total))
    }

    @Test
    fun reservesRemainingSellQuantityOfTheInstrumentOnly() {
        val sells = listOf(
            order("1", side = BrokerOrderSide.SELL, quantity = "10", filled = "4"),
            order("2", side = BrokerOrderSide.SELL, instrument = "b"),
            order("3", status = BrokerOrderStatus.REJECTED, side = BrokerOrderSide.SELL)
        )
        assertEquals(0, BigDecimal("6").compareTo(PaperOrderReservations.sellQuantity(sells, "inst-a")))
    }
}
