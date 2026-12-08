package com.aportiq.core.data

import com.aportiq.core.domain.CashExposureValue
import com.aportiq.core.domain.FxObservation
import com.aportiq.core.domain.FxRateType
import com.aportiq.core.domain.MarketPriceBasis
import com.aportiq.core.domain.MarketPriceObservation
import com.aportiq.core.domain.PortfolioPerformanceSnapshot
import com.aportiq.core.domain.PositionExposureValue
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.math.BigDecimal
import java.util.Base64

/**
 * Deterministic, versioned and lossless encoding of the complete inputs used by
 * PortfolioPerformanceCalculator. Receipt timestamps and RAW/FX source metadata
 * are retained so reports can be rebuilt without consulting today's provider cache.
 */
object PortfolioPerformanceSnapshotCodec {
    private const val MAGIC = "APORTIQ-PERFORMANCE-V1"
    private const val MAX_ITEMS = 100_000

    fun encode(snapshot: PortfolioPerformanceSnapshot): String {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeUTF(MAGIC)
            out.writeUTF(snapshot.baseCurrency)
            out.writeLong(snapshot.valuationAtEpochMillis)
            out.writeUTF(snapshot.fxSelectionPolicyVersion)
            listOf(
                snapshot.cashValueBase, snapshot.marketValueBase, snapshot.totalEquityBase,
                snapshot.openCostBasisBase, snapshot.realizedPnlBase, snapshot.unrealizedPnlBase,
                snapshot.feesBase, snapshot.externalFlowsBase
            ).forEach { out.writeUTF(it.toPlainString()) }

            out.writeInt(snapshot.marketDataUsed.size)
            snapshot.marketDataUsed.forEach { price ->
                out.writeUTF(price.instrumentId)
                out.writeBoolean(price.listingId != null)
                price.listingId?.let(out::writeUTF)
                out.writeUTF(price.currency)
                out.writeUTF(price.price.toPlainString())
                out.writeLong(price.observedAtEpochMillis)
                out.writeUTF(price.source)
                out.writeUTF(price.basis.name)
                out.writeLong(price.receivedAtEpochMillis)
            }

            out.writeInt(snapshot.fxDataUsed.size)
            snapshot.fxDataUsed.forEach { fx ->
                out.writeUTF(fx.baseCurrency)
                out.writeUTF(fx.quoteCurrency)
                out.writeUTF(fx.rate.toPlainString())
                out.writeLong(fx.observedAtEpochMillis)
                out.writeUTF(fx.source)
                out.writeUTF(fx.rateType.name)
                out.writeLong(fx.receivedAtEpochMillis)
            }

            out.writeInt(snapshot.positionExposuresBase.size)
            snapshot.positionExposuresBase.forEach { exposure ->
                out.writeUTF(exposure.instrumentId)
                out.writeBoolean(exposure.listingId != null)
                exposure.listingId?.let(out::writeUTF)
                out.writeUTF(exposure.quoteCurrency)
                out.writeUTF(exposure.marketValueBase.toPlainString())
            }

            out.writeInt(snapshot.cashExposuresBase.size)
            snapshot.cashExposuresBase.forEach { exposure ->
                out.writeUTF(exposure.currency)
                out.writeUTF(exposure.marketValueBase.toPlainString())
            }
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray())
    }

    fun decode(payload: String): PortfolioPerformanceSnapshot {
        require(payload.isNotBlank()) { "Performance snapshot payload is empty" }
        try {
            val bytes = Base64.getUrlDecoder().decode(payload)
            DataInputStream(ByteArrayInputStream(bytes)).use { input ->
                require(input.readUTF() == MAGIC) { "Unsupported performance snapshot payload version" }
                val baseCurrency = input.readUTF()
                val valuationAt = input.readLong()
                val policyVersion = input.readUTF()
                val amounts = List(8) { BigDecimal(input.readUTF()) }

                val marketData = List(readCount(input)) {
                    val instrumentId = input.readUTF()
                    val listingId = if (input.readBoolean()) input.readUTF() else null
                    MarketPriceObservation(
                        instrumentId = instrumentId,
                        listingId = listingId,
                        currency = input.readUTF(),
                        price = BigDecimal(input.readUTF()),
                        observedAtEpochMillis = input.readLong(),
                        source = input.readUTF(),
                        basis = MarketPriceBasis.valueOf(input.readUTF()),
                        receivedAtEpochMillis = input.readLong()
                    )
                }
                val fxData = List(readCount(input)) {
                    FxObservation(
                        baseCurrency = input.readUTF(),
                        quoteCurrency = input.readUTF(),
                        rate = BigDecimal(input.readUTF()),
                        observedAtEpochMillis = input.readLong(),
                        source = input.readUTF(),
                        rateType = FxRateType.valueOf(input.readUTF()),
                        receivedAtEpochMillis = input.readLong()
                    )
                }
                val positions = List(readCount(input)) {
                    val instrumentId = input.readUTF()
                    val listingId = if (input.readBoolean()) input.readUTF() else null
                    PositionExposureValue(
                        instrumentId = instrumentId,
                        listingId = listingId,
                        quoteCurrency = input.readUTF(),
                        marketValueBase = BigDecimal(input.readUTF())
                    )
                }
                val cash = List(readCount(input)) {
                    CashExposureValue(
                        currency = input.readUTF(),
                        marketValueBase = BigDecimal(input.readUTF())
                    )
                }
                require(input.available() == 0) { "Unexpected trailing performance snapshot data" }
                return PortfolioPerformanceSnapshot(
                    baseCurrency = baseCurrency,
                    valuationAtEpochMillis = valuationAt,
                    fxSelectionPolicyVersion = policyVersion,
                    cashValueBase = amounts[0],
                    marketValueBase = amounts[1],
                    totalEquityBase = amounts[2],
                    openCostBasisBase = amounts[3],
                    realizedPnlBase = amounts[4],
                    unrealizedPnlBase = amounts[5],
                    feesBase = amounts[6],
                    externalFlowsBase = amounts[7],
                    marketDataUsed = marketData,
                    fxDataUsed = fxData,
                    positionExposuresBase = positions,
                    cashExposuresBase = cash
                )
            }
        } catch (failure: IllegalArgumentException) {
            throw failure
        } catch (failure: Exception) {
            throw IllegalArgumentException("Corrupted performance snapshot payload", failure)
        }
    }

    private fun readCount(input: DataInputStream): Int =
        input.readInt().also { require(it in 0..MAX_ITEMS) { "Invalid performance snapshot collection size" } }
}
