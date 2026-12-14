package com.aportiq.app

import com.aportiq.core.data.BrokerAccountEntity
import com.aportiq.core.data.BrokerAccountMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** #342: the user always reads which account is active and what kind it is, in words (not only a color). */
class ContextTextTest {
    private fun account(name: String, mode: BrokerAccountMode) = BrokerAccountEntity("id-$name", "MANUAL", name, mode)

    @Test fun anAccountIsNamedWithItsKindInWords() {
        assertEquals("Manual · real", ContextText.accountLabel(account("Manual", BrokerAccountMode.REAL)))
        val paper = account("Pruebas", BrokerAccountMode.PAPER)
        assertEquals("Pruebas · paper (simulada)", ContextText.accountLabel(paper))
    }

    @Test fun theActiveAccountLineSaysWhatItIsOrThatThereIsNone() {
        assertEquals(
            "Cuenta activa: Manual · real",
            ContextText.activeAccountLine(account("Manual", BrokerAccountMode.REAL))
        )
        assertEquals("Sin cuenta activa", ContextText.activeAccountLine(null))
    }

    @Test fun thePaperTabWarnsWhenTheActiveAccountCannotTakePaperOrders() {
        assertEquals(
            "La cuenta activa es real: elige una cuenta paper arriba para crear propuestas.",
            ContextText.paperTabHint(account("Manual", BrokerAccountMode.REAL), hasPaperAccount = true)
        )
        assertEquals(
            "No hay ninguna cuenta paper: créala en la pestaña Cartera (Añadir cuenta, marcada como paper).",
            ContextText.paperTabHint(account("Manual", BrokerAccountMode.REAL), hasPaperAccount = false)
        )
        assertNull(ContextText.paperTabHint(account("Pruebas", BrokerAccountMode.PAPER), hasPaperAccount = true))
    }
}
