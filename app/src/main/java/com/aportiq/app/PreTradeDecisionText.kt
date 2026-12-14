package com.aportiq.app

import com.aportiq.core.domain.PreTradeDecisionRecord
import com.aportiq.core.domain.PreTradeDecisionStatus
import com.aportiq.core.domain.PreTradeRejectionReason
import java.time.ZoneId

/**
 * User-facing text of a pre-trade decision (#288): every reason in Spanish, followed by its code (documented in
 * RISK.md). PreTradeDecisionTextTest fails if a reason has no text of its own.
 */
object PreTradeDecisionText {
    private val texts: Map<PreTradeRejectionReason, String> = mapOf(
        PreTradeRejectionReason.INVALID_EVALUATION_TIME to "el instante de evaluación no es válido",
        PreTradeRejectionReason.INVALID_SIGNAL to "la señal de la estrategia no es válida",
        PreTradeRejectionReason.SIGNAL_ORIGIN_MISMATCH to "el origen de la propuesta no concuerda con su señal",
        PreTradeRejectionReason.INVALID_RISK_PROFILE to "el perfil de riesgo no es válido",
        PreTradeRejectionReason.SIGNAL_EXPIRED to "la señal ha caducado",
        PreTradeRejectionReason.SIGNAL_SCOPE_MISMATCH to "la señal pertenece a otra cartera o instrumento",
        PreTradeRejectionReason.PORTFOLIO_SCOPE_MISMATCH to "la propuesta y el estado son de carteras distintas",
        PreTradeRejectionReason.INSTRUMENT_CLASSIFICATION_SCOPE_MISMATCH to
            "la clasificación verificada es de otro instrumento",
        PreTradeRejectionReason.UNSUPPORTED_SIGNAL_ACTION to "la acción de la señal no está admitida",
        PreTradeRejectionReason.SIGNAL_SIDE_MISMATCH to "el sentido de la orden no coincide con la señal",
        PreTradeRejectionReason.INVALID_PROPOSAL to "la propuesta no es válida o no se puede leer",
        PreTradeRejectionReason.ORDER_VALUE_MISMATCH to "el valor de la orden no cuadra con cantidad, precio y cambio",
        PreTradeRejectionReason.INVALID_PORTFOLIO_STATE to "el estado de la cartera no es coherente",
        PreTradeRejectionReason.INVALID_MARKET_DATA to "falta la cotización o el tipo de cambio del listing",
        PreTradeRejectionReason.MARKET_DATA_SCOPE_MISMATCH to "la cotización es de otro listing o divisa",
        PreTradeRejectionReason.INVALID_PORTFOLIO_VALUATION to
            "no se puede valorar la cartera (faltan precios o tipos de cambio recientes)",
        PreTradeRejectionReason.STALE_MARKET_DATA to "la cotización está desactualizada",
        PreTradeRejectionReason.STALE_PORTFOLIO_VALUATION to "la valoración de la cartera está desactualizada",
        PreTradeRejectionReason.STALE_RISK_SNAPSHOT to "el perfil de riesgo aplicado está desactualizado",
        PreTradeRejectionReason.CURRENCY_MISMATCH to "las divisas de la orden y de la cartera no concuerdan",
        PreTradeRejectionReason.KILL_SWITCH_ACTIVE to "interruptor de emergencia activo",
        PreTradeRejectionReason.MARKET_CLOSED to "mercado cerrado",
        PreTradeRejectionReason.PRICE_DEVIATION_EXCEEDED to "el precio se aleja demasiado de la cotización",
        PreTradeRejectionReason.TRADE_RISK_LIMIT_EXCEEDED to "la pérdida estimada supera el riesgo por operación",
        PreTradeRejectionReason.ORDER_EXPOSURE_LIMIT_EXCEEDED to "la orden supera el tamaño máximo por orden",
        PreTradeRejectionReason.INSTRUMENT_EXPOSURE_LIMIT_EXCEEDED to
            "la exposición al instrumento superaría su límite",
        PreTradeRejectionReason.PORTFOLIO_EXPOSURE_LIMIT_EXCEEDED to
            "la exposición total de la cartera superaría su límite",
        PreTradeRejectionReason.DAILY_LOSS_LIMIT_EXCEEDED to "se ha alcanzado la pérdida diaria máxima",
        PreTradeRejectionReason.DRAWDOWN_LIMIT_EXCEEDED to "se ha alcanzado el drawdown máximo",
        PreTradeRejectionReason.ORDER_FREQUENCY_LIMIT_EXCEEDED to "demasiadas órdenes en la ventana configurada",
        PreTradeRejectionReason.INSUFFICIENT_CASH to
            "efectivo insuficiente en la cuenta paper para la orden y sus costes",
        PreTradeRejectionReason.INSUFFICIENT_POSITION to
            "la cuenta paper no tiene las unidades que se quieren vender",
        PreTradeRejectionReason.MARKET_QUALITY_POLICY_MISSING to "falta la política de calidad de mercado",
        PreTradeRejectionReason.MARKET_LIQUIDITY_DATA_MISSING to
            "faltan 20 sesiones con volumen del listing; sincroniza los cierres EOD",
        PreTradeRejectionReason.DUPLICATE_ORDER_STATUS_UNKNOWN to
            "no se puede saber si ya hay una orden abierta del mismo listing",
        PreTradeRejectionReason.SPREAD_LIMIT_EXCEEDED to "la horquilla compra-venta es demasiado amplia",
        PreTradeRejectionReason.INSUFFICIENT_MARKET_LIQUIDITY to "el listing negocia demasiado poco volumen",
        PreTradeRejectionReason.DUPLICATE_ORDER to "ya hay una orden abierta del mismo listing",
        PreTradeRejectionReason.INVALID_MARKET_QUALITY_DATA to "los datos de calidad de mercado no son válidos",
        PreTradeRejectionReason.INVALID_MARKET_QUALITY_POLICY to "la política de calidad de mercado no es válida",
        PreTradeRejectionReason.STALE_MARKET_QUALITY_DATA to "los datos de calidad de mercado están desactualizados",
        PreTradeRejectionReason.MARKET_QUALITY_SOURCE_MISMATCH to
            "los datos de calidad de mercado vienen de una fuente no autorizada",
        PreTradeRejectionReason.CURRENCY_EXPOSURE_POLICY_MISSING to "falta la política de exposición por divisa",
        PreTradeRejectionReason.CURRENCY_EXPOSURE_DATA_MISSING to "falta la exposición por divisa de cotización",
        PreTradeRejectionReason.CURRENCY_EXPOSURE_LIMIT_EXCEEDED to
            "la exposición a la divisa de cotización superaría su límite",
        PreTradeRejectionReason.INVALID_CURRENCY_EXPOSURE_DATA to "la exposición por divisa no es válida",
        PreTradeRejectionReason.ASSET_CLASS_EXPOSURE_POLICY_MISSING to
            "falta la política de exposición por clase de activo",
        PreTradeRejectionReason.ASSET_CLASS_CLASSIFICATION_MISSING to
            "el instrumento no tiene clase de activo verificada",
        PreTradeRejectionReason.ASSET_CLASS_EXPOSURE_DATA_MISSING to
            "falta la exposición por clase de activo (alguna posición sin clasificar)",
        PreTradeRejectionReason.ASSET_CLASS_EXPOSURE_LIMIT_EXCEEDED to
            "la exposición a una clase de activo superaría su límite",
        PreTradeRejectionReason.INVALID_ASSET_CLASS_CLASSIFICATION to
            "la clasificación del instrumento no es válida o no está vigente",
        PreTradeRejectionReason.INVALID_ASSET_CLASS_EXPOSURE_DATA to "la exposición por clase de activo no es válida",
        PreTradeRejectionReason.RISK_HISTORY_MISSING to
            "falta el snapshot de valoración de un día anterior (se captura una vez al día)",
        PreTradeRejectionReason.RISK_PROFILE_MISSING to "no hay perfil de riesgo activo para la cartera"
    )

    /** The Spanish text of a reason; the bare code only if a reason ever ships without one. */
    fun reason(reason: PreTradeRejectionReason): String = texts[reason] ?: reason.name

    fun describe(decision: PreTradeDecisionRecord): String =
        if (decision.status == PreTradeDecisionStatus.APPROVED) {
            "El control de riesgo aprueba la propuesta."
        } else {
            "El control de riesgo rechaza la propuesta: " +
                decision.reasons.joinToString("; ") { "${reason(it)} (${it.name})" } +
                ". Los códigos están descritos en RISK.md."
        }

    /**
     * One line for the proposal queue (#300): the outcome of the controls, when they ran and, for an approval, until
     * when it lets the proposal be approved (the decision expires; an expired one is evaluated again).
     */
    fun queueStatus(decision: PreTradeDecisionRecord?, nowEpochMillis: Long, zone: ZoneId): String {
        if (decision == null) return "Controles de riesgo: aún no evaluados; se evalúan al aprobar."
        val head = "Controles de riesgo: " + decision.statusWord() +
            " · evaluada " + UiFormat.dateTime(decision.evaluatedAtEpochMillis, zone)
        val expires = UiFormat.time(decision.expiresAtEpochMillis, zone)
        return when {
            decision.status != PreTradeDecisionStatus.APPROVED ->
                head + " · " + decision.reasons.joinToString("; ") { "${reason(it)} (${it.name})" } + "."
            decision.isExpired(nowEpochMillis) ->
                "$head · caducada a las $expires; se evaluará de nuevo al aprobar."
            else -> "$head · válida hasta $expires."
        }
    }

    /** The quote an approval rests on (#246), or null for a decision without one (rejected or from before #246). */
    fun basisLine(decision: PreTradeDecisionRecord, zone: ZoneId): String? = decision.basis?.let { basis ->
        val quote = "Cotización evaluada: bid ${UiFormat.quantity(basis.bidPrice)} · " +
            "ask ${UiFormat.quantity(basis.askPrice)} " +
            "(${basis.quoteSourceId}, ${UiFormat.dateTime(basis.quoteObservedAtEpochMillis, zone)})"
        if (decision.status == PreTradeDecisionStatus.APPROVED) {
            quote + " · la aprobación caduca si el precio medio se mueve más de " +
                "${UiFormat.quantity(basis.maxPriceDeviationBps)} pb o cambian los costes de simulación."
        } else {
            "$quote."
        }
    }

    private fun PreTradeDecisionRecord.statusWord() =
        if (status == PreTradeDecisionStatus.APPROVED) "aprobada" else "rechazada"
}
