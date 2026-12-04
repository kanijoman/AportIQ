package com.aportiq.core.data

import java.util.UUID
import kotlinx.coroutines.flow.Flow

class PortfolioRepository(private val dao: PortfolioDao) {
    fun observePortfolios(): Flow<List<PortfolioEntity>> = dao.observePortfolios()
    suspend fun createPortfolio(name: String, baseCurrency: String) {
        require(name.isNotBlank()) { "Portfolio name is required" }
        require(baseCurrency.matches(Regex("[A-Z]{3}"))) { "Currency must be ISO 4217 code" }
        dao.insertPortfolio(PortfolioEntity(UUID.randomUUID().toString(), name.trim(), baseCurrency, System.currentTimeMillis()))
    }
    suspend fun registerInstrument(instrument: InstrumentEntity) = dao.insertInstrument(instrument)
    suspend fun appendEvent(event: LedgerEventEntity) {
        require(event.id.isNotBlank() && event.portfolioId.isNotBlank())
        dao.insertLedgerEvent(event)
    }
}
