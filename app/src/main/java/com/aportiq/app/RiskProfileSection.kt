package com.aportiq.app

import androidx.compose.ui.semantics.Role
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

/** Portfolio risk-profile form (#286): every save is a new version; without an active one, paper proposals fail. */
@Composable
fun RiskProfileSection(
    form: RiskProfileFormInput?,
    summary: String,
    onSave: (RiskProfileFormInput) -> Unit,
    killSwitchActive: Boolean,
    onKillSwitchChange: (Boolean) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle("Interruptor de emergencia")
        LabelledSwitch(killSwitchActive, onKillSwitchChange, "Activo: se rechaza toda propuesta paper", "Inactivo")
        SectionTitle("Perfil de riesgo de la cartera")
        Text(summary, style = MaterialTheme.typography.bodySmall)
        if (form == null) return@Column
        var draft by rememberSaveable(form, stateSaver = RiskProfileFormInput.Saver) { mutableStateOf(form) }
        RiskProfileField("Riesgo máximo por operación (%)", draft.maxRiskPerTradePct) {
            draft = draft.copy(maxRiskPerTradePct = it)
        }
        RiskProfileField("Exposición máxima por orden (%)", draft.maxOrderExposurePct) {
            draft = draft.copy(maxOrderExposurePct = it)
        }
        RiskProfileField("Exposición máxima por instrumento (%)", draft.maxInstrumentExposurePct) {
            draft = draft.copy(maxInstrumentExposurePct = it)
        }
        RiskProfileField("Exposición máxima de la cartera (%)", draft.maxPortfolioExposurePct) {
            draft = draft.copy(maxPortfolioExposurePct = it)
        }
        RiskProfileField("Pérdida diaria máxima (%)", draft.maxDailyLossPct) {
            draft = draft.copy(maxDailyLossPct = it)
        }
        RiskProfileField("Drawdown máximo (%)", draft.maxDrawdownPct) { draft = draft.copy(maxDrawdownPct = it) }
        RiskProfileField("Antigüedad máxima del dato (días)", draft.maxDataAgeDays) {
            draft = draft.copy(maxDataAgeDays = it)
        }
        RiskProfileField("Desviación máxima de precio (pb)", draft.maxPriceDeviationBps) {
            draft = draft.copy(maxPriceDeviationBps = it)
        }
        RiskProfileField("Órdenes máximas por día", draft.maxOrdersPerDay) { draft = draft.copy(maxOrdersPerDay = it) }
        LabelledSwitch(
            draft.active, { draft = draft.copy(active = it) }, "Activo", "Desactivado: se rechaza toda propuesta paper"
        )
        Button(onClick = { onSave(draft) }) { Text("Guardar nueva versión del perfil") }
    }
}

@Composable
private fun RiskProfileField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun LabelledSwitch(checked: Boolean, onChange: (Boolean) -> Unit, onText: String, offText: String) {
    // The whole row is the switch, so a screen reader announces "<text>, switch" and the label is tappable.
    Row(
        Modifier
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .minimumInteractiveComponentSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Switch(checked = checked, onCheckedChange = null)
        Text(if (checked) onText else offText)
    }
}
