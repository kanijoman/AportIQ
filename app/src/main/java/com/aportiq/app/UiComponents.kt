package com.aportiq.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aportiq.core.data.BrokerAccountMode
import java.math.BigDecimal
import kotlinx.coroutines.delay

/** Tabular figures so amounts line up in columns (docs/UI.md). */
private val TabularFigures = TextStyle(fontFeatureSettings = "tnum")

/** Titled card for one block of data; the only container the screens use for grouped content. */
@Composable
fun DataCard(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionTitle(title)
            content()
        }
    }
}

/** Section heading announced as such by screen readers, so users can jump between sections. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.titleMedium) {
    Text(text, modifier = modifier.semantics { heading() }, style = style)
}

/** Multi-line summary laid out as label/value rows; rows about missing data become warnings. */
@Composable
fun SummaryBlock(text: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SummaryRows.parse(text).forEach { row ->
            when {
                row.warning -> StaleDataNotice(row.value)
                row.label == null -> Text(row.value, style = MaterialTheme.typography.bodyMedium)
                else -> Row(
                    Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = row.spoken() },
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Both texts may wrap at large font scales; neither pushes the other off screen.
                    Text(row.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        row.value, Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.bodyMedium.merge(TabularFigures),
                        textAlign = TextAlign.End
                    )
                }
            }
        }
    }
}

/** Result of the last action; announced politely to screen readers when it changes. */
@Composable
fun StatusMessage(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.bodyMedium
    )
}

/** Signed amount with its currency; the sign and an arrow carry the meaning, the color only reinforces it. */
@Composable
fun MoneyText(
    amount: BigDecimal,
    currency: String,
    modifier: Modifier = Modifier,
    showTrend: Boolean = false
) {
    val semantic = AportIqTheme.semantic
    val color = when {
        !showTrend || amount.signum() == 0 -> MaterialTheme.colorScheme.onSurface
        amount.signum() > 0 -> semantic.gain
        else -> semantic.loss
    }
    val arrow = when {
        !showTrend || amount.signum() == 0 -> ""
        amount.signum() > 0 -> "▲ "
        else -> "▼ "
    }
    Text(
        arrow + UiFormat.money(amount, currency, signed = showTrend),
        modifier = modifier,
        color = color,
        style = MaterialTheme.typography.bodyLarge.merge(TabularFigures)
    )
}

@Composable
fun PercentText(fraction: BigDecimal, modifier: Modifier = Modifier, signed: Boolean = false) {
    Text(
        UiFormat.percent(fraction, signed = signed),
        modifier = modifier,
        style = MaterialTheme.typography.bodyLarge.merge(TabularFigures)
    )
}

/** Account mode label: «paper» is never shown without its tag (docs/UI.md). */
@Composable
fun ModeChip(mode: BrokerAccountMode, modifier: Modifier = Modifier) {
    val isPaper = mode == BrokerAccountMode.PAPER
    StatusChip(
        label = if (isPaper) "PAPER · simulada" else "REAL",
        color = if (isPaper) AportIqTheme.semantic.paper else MaterialTheme.colorScheme.onSurface,
        modifier = modifier
    )
}

/** State label (PENDING, APPROVED, REJECTED...) with its text always visible. */
@Composable
fun StatusChip(label: String, color: Color, modifier: Modifier = Modifier) {
    AssistChip(onClick = {}, label = { Text(label, color = color) }, modifier = modifier)
}

/** Warning for missing or stale data: names what is wrong; never alarms with color alone. */
@Composable
fun StaleDataNotice(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = "Aviso: $text" },
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("⚠", color = AportIqTheme.semantic.warning, modifier = Modifier.clearAndSetSemantics {})
        Text(text, color = AportIqTheme.semantic.warning, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Confirmation for an action that cannot be silently undone. */
@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

/** Wall clock for display only (decision expiry); it ticks every 15 s so a lapsed approval is flagged on screen. */
@Composable
fun rememberNowMillis(): State<Long> = produceState(System.currentTimeMillis()) {
    while (true) {
        delay(NOW_TICK_MILLIS)
        value = System.currentTimeMillis()
    }
}

private const val NOW_TICK_MILLIS = 15_000L
