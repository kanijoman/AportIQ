package com.aportiq.app

import com.aportiq.core.data.BrokerAccountEntity
import com.aportiq.core.data.InstrumentEntity
import com.aportiq.core.data.LedgerEventEntity
import com.aportiq.core.data.ListingEntity
import com.aportiq.core.data.PortfolioEntity
import java.math.BigDecimal
import java.util.UUID

data class RecordPortfolioOperationRequest(
    val portfolio: PortfolioEntity,
    val eventType: String,
    val cashFlowCurrency: String,
    val cashFlow: String,
    val quantity: String,
    val unitPrice: String,
    val fee: String,
    val cashFlowAttribution: String,
    val operationAccountId: String?,
    val brokerAccounts: List<BrokerAccountEntity>,
    val selectedInstrument: InstrumentEntity?,
    val selectedListing: ListingEntity?,
    val transferSourceAccountId: String?,
    val transferTargetAccountId: String?,
    val transferAmount: String
)

interface PortfolioOperationGateway {
    suspend fun appendEvent(event: LedgerEventEntity)
    suspend fun appendTransfer(outgoing: LedgerEventEntity, incoming: LedgerEventEntity)
    suspend fun correctTransfer(portfolioId: String, transferId: String)
}

class PortfolioOperationUseCase(
    private val gateway: PortfolioOperationGateway,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() }
) {
    suspend fun execute(request: RecordPortfolioOperationRequest) {
        if (request.eventType == "TRANSFER") {
            val sourceId = request.transferSourceAccountId
                ?: error("Selecciona la cuenta de origen")
            val targetId = request.transferTargetAccountId
                ?: error("Selecciona la cuenta de destino")
            require(sourceId != targetId) { "Las cuentas de origen y destino deben ser distintas" }
            require(request.brokerAccounts.any { it.id == sourceId } &&
                request.brokerAccounts.any { it.id == targetId }) {
                "Ambas cuentas deben estar vinculadas a la cartera"
            }
            val amount = BigDecimal(request.transferAmount)
            require(amount.signum() > 0) { "El importe de la transferencia debe ser positivo" }
            val timestamp = nowMillis()
            val transferId = newId()
            gateway.appendTransfer(
                LedgerEventEntity(
                    id = newId(), portfolioId = request.portfolio.id, instrumentId = null,
                    type = "TRANSFER_OUT", currency = request.cashFlowCurrency,
                    quantity = "0", unitPrice = "0", fee = "0",
                    cashAmount = amount.negate().toPlainString(), occurredAtEpochMillis = timestamp,
                    brokerAccountId = sourceId, accountAttribution = "ACCOUNT", transferId = transferId
                ),
                LedgerEventEntity(
                    id = newId(), portfolioId = request.portfolio.id, instrumentId = null,
                    type = "TRANSFER_IN", currency = request.cashFlowCurrency,
                    quantity = "0", unitPrice = "0", fee = "0",
                    cashAmount = amount.toPlainString(), occurredAtEpochMillis = timestamp,
                    brokerAccountId = targetId, accountAttribution = "ACCOUNT", transferId = transferId
                )
            )
            return
        }

        val isTrade = request.eventType == "BUY" || request.eventType == "SELL"
        require(request.eventType in setOf("DEPOSIT", "WITHDRAWAL", "BUY", "SELL")) {
            "Tipo de operación no soportado"
        }
        val attribution = if (isTrade) "ACCOUNT" else request.cashFlowAttribution
        require(attribution == "ACCOUNT" || attribution == "PORTFOLIO") {
            "Atribución del movimiento no válida"
        }
        val accountId = if (attribution == "ACCOUNT") {
            request.operationAccountId?.takeIf { id -> request.brokerAccounts.any { it.id == id } }
                ?: error("Selecciona una cuenta vinculada a la cartera")
        } else null

        val quantity = if (isTrade) BigDecimal(request.quantity) else BigDecimal.ZERO
        val price = if (isTrade) BigDecimal(request.unitPrice) else BigDecimal.ZERO
        val fee = if (isTrade) BigDecimal(request.fee) else BigDecimal.ZERO
        val listing = if (isTrade) request.selectedListing
            ?: error("Selecciona un listing activo para la operación") else null
        val instrument = if (isTrade) request.selectedInstrument
            ?: error("Selecciona un instrumento") else null
        if (listing != null && instrument != null) {
            require(listing.instrumentId == instrument.id) {
                "El listing seleccionado no pertenece al instrumento"
            }
        }

        val cash = when (request.eventType) {
            "DEPOSIT" -> BigDecimal(request.cashFlow).also {
                require(it.signum() > 0) { "La aportación debe ser positiva" }
            }
            "WITHDRAWAL" -> BigDecimal(request.cashFlow).also {
                require(it.signum() > 0) { "La retirada debe ser positiva" }
            }.negate()
            "BUY" -> quantity.multiply(price).add(fee).negate()
            "SELL" -> quantity.multiply(price).subtract(fee)
            else -> error("Tipo de operación no soportado")
        }
        gateway.appendEvent(
            LedgerEventEntity(
                id = newId(), portfolioId = request.portfolio.id, instrumentId = instrument?.id,
                type = request.eventType,
                currency = listing?.tradingCurrency
                    ?: if (request.eventType == "DEPOSIT" || request.eventType == "WITHDRAWAL") {
                        request.cashFlowCurrency
                    } else request.portfolio.baseCurrency,
                quantity = quantity.toPlainString(), unitPrice = price.toPlainString(),
                fee = fee.toPlainString(), cashAmount = cash.toPlainString(),
                occurredAtEpochMillis = nowMillis(), brokerAccountId = accountId,
                accountAttribution = attribution, listingId = listing?.id
            )
        )
    }
}
