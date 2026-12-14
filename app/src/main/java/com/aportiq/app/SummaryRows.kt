package com.aportiq.app

/** One display line of a multi-line summary: an optional label, its value and whether it warns about data. */
data class SummaryRow(val label: String?, val value: String, val warning: Boolean = false) {
    /** What a screen reader says for the row: label and value as one sentence, not two unrelated fragments. */
    fun spoken(): String = if (label == null) value else "$label: $value"
}

/** Splits the ViewModel's multi-line summaries into rows the screens lay out as label/value pairs. */
object SummaryRows {
    private const val DASH_SEPARATOR = " — "
    private const val COLON_SEPARATOR = ": "
    private val warningMarkers = listOf("Sin precio", "no disponible")

    fun parse(text: String): List<SummaryRow> =
        text.lines().map { it.trim() }.filter { it.isNotEmpty() }.map(::row)

    private fun row(line: String): SummaryRow {
        val separator = listOf(DASH_SEPARATOR, COLON_SEPARATOR).firstOrNull { line.contains(it) }
        return when {
            warningMarkers.any { line.contains(it) } -> SummaryRow(null, line, warning = true)
            separator == null -> SummaryRow(null, line)
            else -> SummaryRow(line.substringBefore(separator), line.substringAfter(separator))
        }
    }
}
