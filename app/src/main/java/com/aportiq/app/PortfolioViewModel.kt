package com.aportiq.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aportiq.core.data.LedgerEventEntity
import com.aportiq.core.data.PortfolioDatabase
import com.aportiq.core.data.PortfolioRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class PortfolioCommandState(
    val message: String? = null,
    val ledgerRevision: Int = 0
)

class PortfolioViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = PortfolioRepository(PortfolioDatabase.get(application).portfolioDao())
    private val operationUseCase = PortfolioOperationUseCase(
        object : PortfolioOperationGateway {
            override suspend fun appendEvent(event: LedgerEventEntity) = repository.appendEvent(event)
            override suspend fun appendTransfer(outgoing: LedgerEventEntity, incoming: LedgerEventEntity) =
                repository.appendTransfer(outgoing, incoming)
            override suspend fun correctTransfer(portfolioId: String, transferId: String) =
                repository.correctTransfer(portfolioId, transferId)
        }
    )

    private val mutableCommandState = MutableStateFlow(PortfolioCommandState())
    val commandState: StateFlow<PortfolioCommandState> = mutableCommandState.asStateFlow()

    fun recordOperation(request: RecordPortfolioOperationRequest) {
        viewModelScope.launch {
            try {
                operationUseCase.execute(request)
                mutableCommandState.value = mutableCommandState.value.copy(
                    message = if (request.eventType == "TRANSFER") {
                        "Transferencia registrada"
                    } else {
                        "Operación registrada"
                    },
                    ledgerRevision = mutableCommandState.value.ledgerRevision + 1
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutableCommandState.value = mutableCommandState.value.copy(
                    message = failure.message ?: "No se pudo registrar la operación"
                )
            }
        }
    }

    fun correctTransfer(portfolioId: String, transferId: String) {
        viewModelScope.launch {
            try {
                repository.correctTransfer(portfolioId, transferId)
                mutableCommandState.value = mutableCommandState.value.copy(
                    message = "Corrección de transferencia registrada",
                    ledgerRevision = mutableCommandState.value.ledgerRevision + 1
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutableCommandState.value = mutableCommandState.value.copy(
                    message = failure.message ?: "No se pudo corregir la transferencia"
                )
            }
        }
    }

    fun clearMessage() {
        mutableCommandState.value = mutableCommandState.value.copy(message = null)
    }
}
