package com.aportiq.app

/** Spanish text of the update banner (#336). */
object AppUpdateText {
    data class Banner(val message: String, val action: String?, val dismiss: String?)

    fun of(prompt: UpdatePrompt): Banner? = when (prompt) {
        UpdatePrompt.NONE -> null
        UpdatePrompt.OFFER -> Banner("Hay una versión nueva de AportIQ.", "Actualizar", "Ahora no")
        UpdatePrompt.DOWNLOADING ->
            Banner("Descargando la actualización en segundo plano. Puedes seguir usando la app.", null, null)
        UpdatePrompt.RESTART ->
            Banner("Actualización descargada. Reinicia para instalarla; tus datos no se pierden.", "Reiniciar", null)
    }
}
