package com.aportiq.app

import com.aportiq.core.data.BrokerAccountEntity
import com.aportiq.core.data.BrokerAccountMode

/** Spanish wording of the active portfolio/account context (#342); the kind of account is always spelled out. */
object ContextText {
    fun accountLabel(account: BrokerAccountEntity): String =
        "${account.displayName} · " + if (account.mode == BrokerAccountMode.PAPER) "paper (simulada)" else "real"

    fun activeAccountLine(account: BrokerAccountEntity?): String =
        account?.let { "Cuenta activa: ${accountLabel(it)}" } ?: "Sin cuenta activa"

    /** What the Paper tab tells when the active account cannot take paper orders; null when it can. */
    fun paperTabHint(active: BrokerAccountEntity?, hasPaperAccount: Boolean): String? = when {
        active?.mode == BrokerAccountMode.PAPER -> null
        !hasPaperAccount ->
            "No hay ninguna cuenta paper: créala en la pestaña Cartera (Añadir cuenta, marcada como paper)."
        else -> "La cuenta activa es real: elige una cuenta paper arriba para crear propuestas."
    }
}
