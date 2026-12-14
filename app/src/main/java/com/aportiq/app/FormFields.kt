package com.aportiq.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal const val ISO_CURRENCY_LENGTH = 3
internal const val MIC_LENGTH = 4
internal const val ID_PREVIEW_LENGTH = 8
private val ChipSpacing = 6.dp
private val FieldSpacing = 8.dp

/** Text field with a label; the only text input the forms use, so look and width stay uniform. */
@Composable
internal fun Field(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(value, onValueChange, label = { Text(label) }, modifier = modifier.fillMaxWidth())
}

/** Chips or buttons side by side that wrap onto further lines when the screen or the font scale leaves no room. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun ChipRow(content: @Composable FlowRowScope.() -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(ChipSpacing),
        verticalArrangement = Arrangement.spacedBy(ChipSpacing),
        content = content
    )
}

@Composable
internal fun FieldRow(content: @Composable RowScope.() -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(FieldSpacing), content = content)
}
