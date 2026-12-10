package com.aportiq.app

import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.aportiq.core.data.ListingEntity
import com.aportiq.core.domain.AssetClass
import com.aportiq.core.domain.ListingStatus

private const val CLASS_CHIPS_PER_ROW = 3
internal val MIC_PATTERN = Regex("[A-Z0-9]{4}")
private val CURRENCY_PATTERN = Regex("[A-Z]{3}")

@Composable
fun InstrumentsSection(portfolioViewModel: PortfolioViewModel, screenState: PortfolioScreenState) {
    val selectedInstrumentId = screenState.selectedInstrumentId
    Text("Instrumentos y mercados", style = MaterialTheme.typography.titleMedium)
    Text(
        "Selecciona un instrumento económico y, después, su listing concreto. " +
            "La moneda de la cartera no determina la moneda de negociación."
    )
    InstrumentPicker(portfolioViewModel, screenState)
    if (selectedInstrumentId != null) {
        HorizontalDivider()
        ClassificationBlock(portfolioViewModel, screenState)
    }
    NewListingForm(portfolioViewModel, selectedInstrumentId)
    if (screenState.selectedListingId != null) {
        HorizontalDivider()
        ProviderMappingForm(portfolioViewModel, screenState.selectedListingId)
    }
    HorizontalDivider()
    SessionOverrideForm(portfolioViewModel)
}

@Composable
private fun InstrumentPicker(portfolioViewModel: PortfolioViewModel, screenState: PortfolioScreenState) {
    val selectedInstrumentId = screenState.selectedInstrumentId
    FilterChip(
        selected = selectedInstrumentId == null,
        onClick = { portfolioViewModel.selectInstrument(null) },
        label = { Text("Nuevo instrumento") }
    )
    screenState.instruments.forEach { instrument ->
        FilterChip(
            selected = selectedInstrumentId == instrument.id,
            onClick = { portfolioViewModel.selectInstrument(instrument.id) },
            label = { Text("${instrument.name} · ${instrument.symbol}") }
        )
    }
    if (selectedInstrumentId != null) {
        Text("Listings disponibles")
        screenState.listings.forEach { listing ->
            FilterChip(
                selected = screenState.selectedListingId == listing.id,
                onClick = { portfolioViewModel.selectListing(listing.id) },
                enabled = isSelectableNow(listing, System.currentTimeMillis()),
                label = { Text(listingLabel(listing)) }
            )
        }
    }
}

private fun listingLabel(listing: ListingEntity) =
    "${listing.localSymbol} · ${listing.mic} · ${listing.tradingCurrency} · ${listing.status}"

private fun isSelectableNow(listing: ListingEntity, now: Long): Boolean =
    listing.status == ListingStatus.ACTIVE.name &&
        (listing.validFromEpochMillis?.let { now >= it } ?: true) &&
        (listing.validToEpochMillis?.let { now <= it } ?: true)

@Composable
private fun ClassificationBlock(portfolioViewModel: PortfolioViewModel, screenState: PortfolioScreenState) {
    Text("Clasificación de riesgo", style = MaterialTheme.typography.titleSmall)
    Text(
        "La clasificación requiere confirmación explícita. " +
            "No se infiere del ticker, del proveedor ni del campo histórico assetType."
    )
    Text(screenState.assetClassificationSummary, style = MaterialTheme.typography.bodySmall)
    AssetClass.entries.filter { it != AssetClass.CASH }.chunked(CLASS_CHIPS_PER_ROW).forEach { classRow ->
        ChipRow {
            classRow.forEach { assetClass ->
                FilterChip(
                    selected = screenState.assetClassSelection == assetClass.name,
                    onClick = { portfolioViewModel.selectAssetClass(assetClass.name) },
                    label = { Text(assetClass.name) }
                )
            }
        }
    }
    Button(onClick = portfolioViewModel::confirmSelectedInstrumentClassification) {
        Text("Confirmar clasificación seleccionada")
    }
}

@Composable
private fun NewListingForm(portfolioViewModel: PortfolioViewModel, selectedInstrumentId: String?) {
    var instrumentName by rememberSaveable { mutableStateOf("") }
    var instrumentType by rememberSaveable { mutableStateOf("EQUITY") }
    var listingMic by rememberSaveable { mutableStateOf("") }
    var listingSymbol by rememberSaveable { mutableStateOf("") }
    var listingCurrency by rememberSaveable { mutableStateOf("USD") }
    var listingTimezone by rememberSaveable { mutableStateOf("America/New_York") }
    var listingCalendar by rememberSaveable { mutableStateOf("XNAS") }

    NewInstrumentFields(selectedInstrumentId == null, instrumentName, { instrumentName = it }, instrumentType) {
        instrumentType = it.uppercase()
    }
    Field("Símbolo local", listingSymbol, { listingSymbol = it.uppercase() })
    MicCurrencyFields(listingMic, { listingMic = it }, listingCurrency, { listingCurrency = it })
    Field("Zona horaria IANA", listingTimezone, { listingTimezone = it })
    Field("Calendario de mercado", listingCalendar, { listingCalendar = it.uppercase() })
    Button(
        onClick = {
            portfolioViewModel.registerListing(
                RegisterListingRequest(
                    instrumentName = instrumentName,
                    instrumentType = instrumentType,
                    mic = listingMic,
                    localSymbol = listingSymbol,
                    tradingCurrency = listingCurrency,
                    timezone = listingTimezone,
                    calendarId = listingCalendar
                )
            )
            instrumentName = ""
            listingSymbol = ""
        },
        enabled = listOf(listingSymbol, listingTimezone, listingCalendar).none { it.isBlank() } &&
            listingMic.matches(MIC_PATTERN) && listingCurrency.matches(CURRENCY_PATTERN) &&
            (selectedInstrumentId != null || instrumentName.isNotBlank() && instrumentType.isNotBlank())
    ) { Text(if (selectedInstrumentId == null) "Crear instrumento y listing" else "Añadir listing") }
}

@Composable
private fun NewInstrumentFields(
    isNewInstrument: Boolean,
    name: String,
    onName: (String) -> Unit,
    type: String,
    onType: (String) -> Unit
) {
    Text(if (isNewInstrument) "Crear instrumento y primer listing" else "Añadir otro listing")
    if (isNewInstrument) {
        Field("Nombre del instrumento", name, onName)
        Field("Tipo (EQUITY, ETC...)", type, onType)
    }
}

@Composable
private fun MicCurrencyFields(
    mic: String,
    onMic: (String) -> Unit,
    currency: String,
    onCurrency: (String) -> Unit
) {
    FieldRow {
        Field("MIC", mic, { onMic(it.uppercase().take(MIC_LENGTH)) }, Modifier.weight(1f))
        Field("Divisa", currency, { onCurrency(it.uppercase().take(ISO_CURRENCY_LENGTH)) }, Modifier.weight(1f))
    }
}
