package com.aportiq.app

/** The app's flows (docs/UI.md). The order is the bottom bar order and [ordinal] is what is saved. */
enum class AppTab(val label: String, val glyph: String) {
    PORTFOLIO("Cartera", "◈"),
    OPERATIONS("Operaciones", "⇄"),
    PAPER("Paper", "◇"),
    RISK("Riesgo", "△"),
    REPORTS("Informes", "▤");

    companion object {
        /** Restores a saved index; an unknown one (an older build) falls back to the first tab. */
        fun fromIndex(index: Int): AppTab = entries.getOrElse(index) { PORTFOLIO }
    }
}
