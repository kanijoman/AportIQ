package com.aportiq.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** #349: «Acerca de» tells exactly which build is installed. */
class AboutTextTest {
    @Test fun aReleaseBuildNamesVersionCodeAndPrivacyPolicy() {
        assertEquals(
            listOf(
                "AportIQ 0.2.1",
                "Código de versión: 7",
                "Compilación: release",
                "Política de privacidad: https://kanijoman.github.io/AportIQ/privacidad/"
            ),
            AboutText.lines(versionName = "0.2.1", versionCode = 7, debuggable = false)
        )
    }

    @Test fun aDebugBuildIsSaidToBeDebug() {
        assertEquals("Compilación: debug", AboutText.lines("0.1.0", 1, debuggable = true)[2])
    }
}
