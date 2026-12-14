package com.aportiq.app

import com.aportiq.core.data.DecisionDeniedException
import com.aportiq.core.domain.MarketDenial

/** Spanish text of why an approved order was not sent (#246); the structured reason comes from the repository. */
object ApprovalDenialText {
    private const val HEAD = "La orden no se envía: "
    private const val RETRY = " Vuelve a aprobarla para evaluarla de nuevo."

    fun describe(denied: DecisionDeniedException): String = HEAD + when (denied.marketDenial) {
        null -> "la última decisión de riesgo no aprueba esta propuesta o ha caducado."
        MarketDenial.PRICE_MOVED -> "el precio se movió desde la decisión más de lo que permite el perfil de riesgo."
        MarketDenial.COSTS_CHANGED -> "los costes de simulación cambiaron desde la decisión."
        MarketDenial.NO_BASIS -> "la decisión no guardó la cotización con la que se evaluó."
        MarketDenial.NO_CURRENT_MARKET -> "no hay una cotización actual con la que comprobar la decisión."
    } + RETRY
}
