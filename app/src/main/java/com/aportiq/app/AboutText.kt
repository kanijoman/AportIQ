package com.aportiq.app

/** The lines of the «Acerca de» dialog (#349). */
object AboutText {
    const val PRIVACY_URL = "https://kanijoman.github.io/AportIQ/privacidad/"

    fun lines(versionName: String, versionCode: Long, debuggable: Boolean): List<String> = listOf(
        "AportIQ $versionName",
        "Código de versión: $versionCode",
        "Compilación: ${if (debuggable) "debug" else "release"}",
        "Política de privacidad: $PRIVACY_URL"
    )
}
