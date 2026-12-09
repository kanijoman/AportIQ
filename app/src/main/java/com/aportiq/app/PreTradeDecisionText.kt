package com.aportiq.app

import com.aportiq.core.domain.PreTradeDecisionRecord
import com.aportiq.core.domain.PreTradeDecisionStatus
import com.aportiq.core.domain.PreTradeRejectionReason

/** User-facing text of a pre-trade decision (#288). Causes the user can fix are explained; the rest keep their code. */
object PreTradeDecisionText {
    private val explained = mapOf(
        PreTradeRejectionReason.RISK_PROFILE_MISSING to "no hay perfil de riesgo activo para la cartera",
        PreTradeRejectionReason.RISK_HISTORY_MISSING to
            "falta el snapshot de valoración de un día anterior (se captura una vez al día)",
        PreTradeRejectionReason.KILL_SWITCH_ACTIVE to "interruptor de emergencia activo",
        PreTradeRejectionReason.INVALID_MARKET_DATA to "falta la cotización o el tipo de cambio del listing",
        PreTradeRejectionReason.INVALID_PORTFOLIO_VALUATION to
            "no se puede valorar la cartera (faltan precios o tipos de cambio recientes)",
        PreTradeRejectionReason.MARKET_LIQUIDITY_DATA_MISSING to
            "faltan 20 sesiones con volumen del listing; sincroniza los cierres EOD",
        PreTradeRejectionReason.MARKET_CLOSED to "mercado cerrado"
    )

    fun describe(decision: PreTradeDecisionRecord): String =
        if (decision.status == PreTradeDecisionStatus.APPROVED) {
            "El control de riesgo aprueba la propuesta."
        } else {
            "El control de riesgo rechaza la propuesta: " +
                decision.reasons.joinToString("; ") { explained[it] ?: it.name } +
                ". Los códigos están descritos en RISK.md."
        }
}
