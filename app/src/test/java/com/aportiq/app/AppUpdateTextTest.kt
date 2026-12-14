package com.aportiq.app

import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Test

/** #336: what the update banner says, in Spanish, and nothing when there is nothing to say. */
class AppUpdateTextTest {
    @Test fun eachPromptHasItsMessageAndActions() {
        assertNull(AppUpdateText.of(UpdatePrompt.NONE))
        assertEquals(
            AppUpdateText.Banner("Hay una versión nueva de AportIQ.", "Actualizar", "Ahora no"),
            AppUpdateText.of(UpdatePrompt.OFFER)
        )
        val downloading = "Descargando la actualización en segundo plano. Puedes seguir usando la app."
        assertEquals(AppUpdateText.Banner(downloading, null, null), AppUpdateText.of(UpdatePrompt.DOWNLOADING))
        val ready = "Actualización descargada. Reinicia para instalarla; tus datos no se pierden."
        assertEquals(AppUpdateText.Banner(ready, "Reiniciar", null), AppUpdateText.of(UpdatePrompt.RESTART))
    }
}
