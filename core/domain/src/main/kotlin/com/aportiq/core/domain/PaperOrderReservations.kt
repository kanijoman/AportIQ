package com.aportiq.core.domain

import java.math.BigDecimal

/**
 * Cash and units that open paper orders hold back. The simulator and the pre-trade gate (#319) both read it, so an
 * order the gate approves cannot be refused by the simulator for lack of unreserved balance.
 */
object PaperOrderReservations {
    private val openStatuses = setOf(BrokerOrderStatus.ACCEPTED, BrokerOrderStatus.PARTIALLY_FILLED)

    /**
     * Remaining notional plus estimated fee of the open BUY orders of one currency, across every instrument.
     * [priceOf] is the price each order reserves at (null: nothing reserved); [excludingOrderId] skips one order.
     */
    fun buyCash(
        orders: Iterable<BrokerOrder>,
        policy: PaperExecutionPolicy,
        currency: String,
        excludingOrderId: String? = null,
        priceOf: (BrokerOrder) -> BigDecimal? = { it.limitPrice }
    ): BigDecimal = orders.asSequence()
        .filter {
            it.side == BrokerOrderSide.BUY && it.status in openStatuses &&
                it.currency == currency && it.brokerOrderId != excludingOrderId
        }
        .fold(BigDecimal.ZERO) { total, order ->
            val price = priceOf(order) ?: return@fold total
            val notional = order.quantity.subtract(order.filledQuantity).multiply(price)
            total.add(notional).add(policy.fixedFee.add(notional.multiply(policy.proportionalFeeRate)))
        }

    /** Remaining quantity of the open SELL orders of one instrument. */
    fun sellQuantity(orders: Iterable<BrokerOrder>, instrumentId: String): BigDecimal = orders.asSequence()
        .filter { it.side == BrokerOrderSide.SELL && it.instrumentId == instrumentId && it.status in openStatuses }
        .fold(BigDecimal.ZERO) { total, order -> total.add(order.quantity.subtract(order.filledQuantity)) }
}
