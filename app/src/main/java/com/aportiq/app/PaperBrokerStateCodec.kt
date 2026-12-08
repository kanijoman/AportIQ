package com.aportiq.app

import com.aportiq.core.domain.*
import java.math.BigDecimal
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lossless, explicit JSON codec for the paper simulator snapshot.
 * Decimal values are always encoded as strings; never as JSON floating point numbers.
 */
object PaperBrokerStateCodec {
    fun encode(snapshot: PaperBrokerStateSnapshot): String {
        require(snapshot.schemaVersion == CURRENT_SCHEMA_VERSION) { "Unsupported PaperBroker state schema" }
        val root = JSONObject()
            .put("schemaVersion", snapshot.schemaVersion)
            .put("orderSequence", snapshot.orderSequence)
            .put("executionSequence", snapshot.executionSequence)
            .put("accounts", JSONArray().apply {
                snapshot.accounts.forEach { account ->
                    put(JSONObject()
                        .put("accountId", account.accountId)
                        .put("cash", account.cash.toPlainString())
                        .put("positions", JSONArray().apply {
                            account.positions.forEach { position ->
                                put(JSONObject()
                                    .put("instrumentId", position.instrumentId)
                                    .put("quantity", position.quantity.toPlainString())
                                    .put("averageEntryPrice", position.averageEntryPrice.toPlainString()))
                            }
                        }))
                }
            })
            .put("requests", JSONArray().apply {
                snapshot.requests.forEach { entry ->
                    put(JSONObject()
                        .put("accountId", entry.accountId)
                        .put("clientOrderId", entry.clientOrderId)
                        .put("request", encodeRequest(entry.request)))
                }
            })
            .put("orders", JSONArray().apply { snapshot.orders.forEach { put(encodeOrder(it)) } })
            .put("executions", JSONArray().apply { snapshot.executions.forEach { put(encodeExecution(it)) } })
            .put("orderSessionCloses", encodeLongMap(snapshot.orderSessionCloses))
            .put("buyReservationPrices", encodeDecimalMap(snapshot.buyReservationPrices))
            .put("latestQuoteTimestamps", encodeLongMap(snapshot.latestQuoteTimestamps))
            .put("latestBidQuoteTimestamps", encodeLongMap(snapshot.latestBidQuoteTimestamps))
            .put("latestAskQuoteTimestamps", encodeLongMap(snapshot.latestAskQuoteTimestamps))
            .put("quoteLiquidity", JSONArray().apply {
                snapshot.quoteLiquidity.forEach { quote ->
                    put(JSONObject()
                        .put("instrumentId", quote.instrumentId)
                        .put("marketId", quote.marketId)
                        .put("currency", quote.currency)
                        .put("observedAtEpochMillis", quote.observedAtEpochMillis)
                        .put("bidRemaining", quote.bidRemaining.toPlainString())
                        .put("askRemaining", quote.askRemaining.toPlainString())
                        .put("bidObservedAtEpochMillis", quote.bidObservedAtEpochMillis)
                        .put("askObservedAtEpochMillis", quote.askObservedAtEpochMillis)
                        .put("source", quote.source).apply {
                            quote.bidPrice?.let { put("bidPrice", it.toPlainString()) }
                            quote.askPrice?.let { put("askPrice", it.toPlainString()) }
                            quote.bidAvailableQuantity?.let { put("bidAvailableQuantity", it.toPlainString()) }
                            quote.askAvailableQuantity?.let { put("askAvailableQuantity", it.toPlainString()) }
                        })
                }
            })
        return root.toString()
    }

    fun decode(payload: String): PaperBrokerStateSnapshot {
        require(payload.isNotBlank()) { "PaperBroker state payload is empty" }
        return try {
            val root = JSONObject(payload)
            val version = root.getInt("schemaVersion")
            require(version == CURRENT_SCHEMA_VERSION) { "Unsupported PaperBroker state schema: $version" }
            PaperBrokerStateSnapshot(
                schemaVersion = version,
                accounts = root.getJSONArray("accounts").objects().map { account ->
                    PaperBrokerAccountStateSnapshot(
                        accountId = account.getString("accountId"),
                        cash = account.decimal("cash"),
                        positions = account.getJSONArray("positions").objects().map { position ->
                            PaperBrokerPositionStateSnapshot(
                                position.getString("instrumentId"),
                                position.decimal("quantity"),
                                position.decimal("averageEntryPrice")
                            )
                        }
                    )
                },
                requests = root.getJSONArray("requests").objects().map { entry ->
                    PaperBrokerRequestSnapshot(
                        entry.getString("accountId"),
                        entry.getString("clientOrderId"),
                        decodeRequest(entry.getJSONObject("request"))
                    )
                },
                orders = root.getJSONArray("orders").objects().map(::decodeOrder),
                executions = root.getJSONArray("executions").objects().map(::decodeExecution),
                orderSessionCloses = root.getJSONObject("orderSessionCloses").longMap(),
                buyReservationPrices = root.getJSONObject("buyReservationPrices").decimalMap(),
                latestQuoteTimestamps = root.getJSONObject("latestQuoteTimestamps").longMap(),
                quoteLiquidity = root.getJSONArray("quoteLiquidity").objects().map { quote ->
                    PaperBrokerQuoteLiquiditySnapshot(
                        quote.getString("instrumentId"),
                        quote.getString("marketId"),
                        quote.getString("currency"),
                        quote.getLong("observedAtEpochMillis"),
                        quote.decimal("bidRemaining"),
                        quote.decimal("askRemaining"),
                        quote.optLong("bidObservedAtEpochMillis", quote.getLong("observedAtEpochMillis")),
                        quote.optLong("askObservedAtEpochMillis", quote.getLong("observedAtEpochMillis")),
                        quote.optString("source", "UNSPECIFIED"),
                        quote.optString("bidPrice").takeIf { it.isNotBlank() }?.let { BigDecimal(it) },
                        quote.optString("askPrice").takeIf { it.isNotBlank() }?.let { BigDecimal(it) },
                        quote.optString("bidAvailableQuantity").takeIf { it.isNotBlank() }?.let { BigDecimal(it) },
                        quote.optString("askAvailableQuantity").takeIf { it.isNotBlank() }?.let { BigDecimal(it) }
                    )
                },
                orderSequence = root.getLong("orderSequence"),
                executionSequence = root.getLong("executionSequence"),
                latestBidQuoteTimestamps = root.optJSONObject("latestBidQuoteTimestamps")?.longMap() ?: emptyMap(),
                latestAskQuoteTimestamps = root.optJSONObject("latestAskQuoteTimestamps")?.longMap() ?: emptyMap()
            )
        } catch (failure: IllegalArgumentException) {
            throw failure
        } catch (failure: Exception) {
            throw IllegalArgumentException("Invalid PaperBroker state payload", failure)
        }
    }

    fun encodeRequestPayload(request: BrokerOrderRequest): String = encodeRequest(request).toString()

    fun decodeRequestPayload(payload: String): BrokerOrderRequest = try {
        decodeRequest(JSONObject(payload))
    } catch (failure: Exception) {
        throw IllegalArgumentException("Invalid paper order request payload", failure)
    }

    private fun encodeRequest(request: BrokerOrderRequest) = JSONObject()
        .put("clientOrderId", request.clientOrderId)
        .put("accountId", request.accountId)
        .put("instrumentId", request.instrumentId)
        .put("side", request.side.name)
        .put("orderType", request.orderType.name)
        .put("quantity", request.quantity.toPlainString())
        .put("limitPrice", request.limitPrice?.toPlainString())
        .put("stopPrice", request.stopPrice?.toPlainString())
        .put("currency", request.currency)
        .put("timeInForce", request.timeInForce.name)

    private fun decodeRequest(value: JSONObject) = BrokerOrderRequest(
        clientOrderId = value.getString("clientOrderId"),
        accountId = value.getString("accountId"),
        instrumentId = value.getString("instrumentId"),
        side = BrokerOrderSide.valueOf(value.getString("side")),
        orderType = BrokerOrderType.valueOf(value.getString("orderType")),
        quantity = value.decimal("quantity"),
        limitPrice = value.optionalDecimal("limitPrice"),
        stopPrice = value.optionalDecimal("stopPrice"),
        currency = value.getString("currency"),
        timeInForce = BrokerTimeInForce.valueOf(value.getString("timeInForce"))
    )

    fun encodeOrderPayload(order: BrokerOrder): String = encodeOrder(order).toString()

    fun decodeOrderPayload(payload: String): BrokerOrder = try {
        decodeOrder(JSONObject(payload))
    } catch (failure: Exception) {
        throw IllegalArgumentException("Invalid paper order payload", failure)
    }

    private fun encodeOrder(order: BrokerOrder) = JSONObject()
        .put("brokerOrderId", order.brokerOrderId)
        .put("clientOrderId", order.clientOrderId)
        .put("accountId", order.accountId)
        .put("instrumentId", order.instrumentId)
        .put("side", order.side.name)
        .put("orderType", order.orderType.name)
        .put("quantity", order.quantity.toPlainString())
        .put("filledQuantity", order.filledQuantity.toPlainString())
        .put("limitPrice", order.limitPrice?.toPlainString())
        .put("stopPrice", order.stopPrice?.toPlainString())
        .put("currency", order.currency)
        .put("timeInForce", order.timeInForce.name)
        .put("status", order.status.name)
        .put("submittedAtEpochMillis", order.submittedAtEpochMillis)
        .put("updatedAtEpochMillis", order.updatedAtEpochMillis)
        .put("rejectionReason", order.rejectionReason)

    private fun decodeOrder(value: JSONObject) = BrokerOrder(
        brokerOrderId = value.getString("brokerOrderId"),
        clientOrderId = value.getString("clientOrderId"),
        accountId = value.getString("accountId"),
        instrumentId = value.getString("instrumentId"),
        side = BrokerOrderSide.valueOf(value.getString("side")),
        orderType = BrokerOrderType.valueOf(value.getString("orderType")),
        quantity = value.decimal("quantity"),
        filledQuantity = value.decimal("filledQuantity"),
        limitPrice = value.optionalDecimal("limitPrice"),
        stopPrice = value.optionalDecimal("stopPrice"),
        currency = value.getString("currency"),
        timeInForce = BrokerTimeInForce.valueOf(value.getString("timeInForce")),
        status = BrokerOrderStatus.valueOf(value.getString("status")),
        submittedAtEpochMillis = value.getLong("submittedAtEpochMillis"),
        updatedAtEpochMillis = value.getLong("updatedAtEpochMillis"),
        rejectionReason = value.optString("rejectionReason").takeUnless { it == "null" || it.isEmpty() }
    )

    private fun encodeExecution(execution: BrokerExecution) = JSONObject()
        .put("executionId", execution.executionId)
        .put("brokerOrderId", execution.brokerOrderId)
        .put("accountId", execution.accountId)
        .put("instrumentId", execution.instrumentId)
        .put("side", execution.side.name)
        .put("quantity", execution.quantity.toPlainString())
        .put("price", execution.price.toPlainString())
        .put("fee", execution.fee.toPlainString())
        .put("currency", execution.currency)
        .put("executedAtEpochMillis", execution.executedAtEpochMillis)

    private fun decodeExecution(value: JSONObject) = BrokerExecution(
        executionId = value.getString("executionId"),
        brokerOrderId = value.getString("brokerOrderId"),
        accountId = value.getString("accountId"),
        instrumentId = value.getString("instrumentId"),
        side = BrokerOrderSide.valueOf(value.getString("side")),
        quantity = value.decimal("quantity"),
        price = value.decimal("price"),
        fee = value.decimal("fee"),
        currency = value.getString("currency"),
        executedAtEpochMillis = value.getLong("executedAtEpochMillis")
    )

    private fun encodeLongMap(values: Map<String, Long>) = JSONObject().apply {
        values.forEach { (key, value) -> put(key, value) }
    }

    private fun encodeDecimalMap(values: Map<String, java.math.BigDecimal>) = JSONObject().apply {
        values.forEach { (key, value) -> put(key, value.toPlainString()) }
    }

    private fun JSONObject.longMap(): Map<String, Long> =
        keys().asSequence().associateWith { getLong(it) }

    private fun JSONObject.decimalMap(): Map<String, java.math.BigDecimal> =
        keys().asSequence().associateWith { java.math.BigDecimal(getString(it)) }

    private fun JSONObject.decimal(key: String) = java.math.BigDecimal(getString(key))
    private fun JSONObject.optionalDecimal(key: String) =
        if (isNull(key)) null else java.math.BigDecimal(getString(key))

    private fun JSONArray.objects(): List<JSONObject> =
        (0 until length()).map { getJSONObject(it) }

    const val CURRENT_SCHEMA_VERSION = 1
}
