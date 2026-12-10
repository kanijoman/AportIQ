package com.aportiq.app

import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.aportiq.core.domain.MarketSessionOverrideType

private val SESSION_DATE_PATTERN = Regex("""\d{4}-\d{2}-\d{2}""")
private val CLOSE_TIME_PATTERN = Regex("\\d{2}:\\d{2}")

@Composable
internal fun ProviderMappingForm(portfolioViewModel: PortfolioViewModel, listingId: String) {
    var providerSymbol by rememberSaveable { mutableStateOf("") }
    var providerExchange by rememberSaveable { mutableStateOf("") }
    Text("Mapping de proveedor EODHD", style = MaterialTheme.typography.titleSmall)
    Text(
        "Introduce el símbolo y código de exchange exactos de EODHD. " +
            "Al confirmar, el mapping queda marcado como verificado por el usuario."
    )
    Field("Símbolo EODHD (p. ej. AAPL.US)", providerSymbol, { providerSymbol = it.trim() })
    Field("Exchange EODHD (p. ej. US)", providerExchange, { providerExchange = it.uppercase() })
    Button(
        onClick = {
            portfolioViewModel.registerEodhdMapping(listingId, providerSymbol, providerExchange)
            providerSymbol = ""
            providerExchange = ""
        },
        enabled = providerSymbol.isNotBlank() && providerExchange.isNotBlank()
    ) { Text("Confirmar mapping EODHD") }
}

@Composable
internal fun SessionOverrideForm(portfolioViewModel: PortfolioViewModel) {
    var exchange by rememberSaveable { mutableStateOf("") }
    var sessionDate by rememberSaveable { mutableStateOf("") }
    var announcedAt by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf(MarketSessionOverrideType.FULL_CLOSURE) }
    var closeTime by rememberSaveable { mutableStateOf("") }
    var bulletinUrl by rememberSaveable { mutableStateOf("") }
    var decreeUrl by rememberSaveable { mutableStateOf("") }

    SessionOverrideIntro()
    Field("MIC del mercado (p. ej. XNYS)", exchange, { exchange = it.uppercase().take(MIC_LENGTH) })
    Field("Fecha de sesión (AAAA-MM-DD)", sessionDate, { sessionDate = it })
    OverrideTypeChips(type) { type = it }
    if (type != MarketSessionOverrideType.FULL_CLOSURE) {
        Field("Hora local de cierre (HH:MM)", closeTime, { closeTime = it })
    }
    Field("Anunciado en UTC (AAAA-MM-DDTHH:MM:SSZ)", announcedAt, { announcedAt = it })
    UrlFields(bulletinUrl, { bulletinUrl = it }, decreeUrl, { decreeUrl = it })
    Button(
        onClick = {
            portfolioViewModel.recordMarketSessionOverride(
                exchangeCode = exchange,
                sessionDate = sessionDate,
                type = type,
                finalCloseTimeLocal = closeTime,
                announcedAtUtc = announcedAt,
                operatorBulletinUrl = bulletinUrl,
                governmentDecreeUrl = decreeUrl
            )
            sessionDate = ""
            announcedAt = ""
            closeTime = ""
            bulletinUrl = ""
            decreeUrl = ""
        },
        enabled = isOverrideValid(exchange, sessionDate, announcedAt, bulletinUrl, type, closeTime)
    ) { Text("Guardar excepción oficial") }
}

@Composable
private fun SessionOverrideIntro() {
    Text("Excepción extraordinaria de mercado", style = MaterialTheme.typography.titleSmall)
    Text(
        "Registra el boletín oficial del operador cuando una decisión extraordinaria altere la sesión. " +
            "El decreto es evidencia complementaria."
    )
}

@Suppress("LongParameterList")
private fun isOverrideValid(
    exchange: String,
    sessionDate: String,
    announcedAt: String,
    bulletinUrl: String,
    type: MarketSessionOverrideType,
    closeTime: String
) = exchange.matches(MIC_PATTERN) && sessionDate.matches(SESSION_DATE_PATTERN) &&
    announcedAt.endsWith("Z") && bulletinUrl.startsWith("https://") &&
    (type != MarketSessionOverrideType.EARLY_CLOSE || closeTime.matches(CLOSE_TIME_PATTERN))

@Composable
private fun UrlFields(bulletin: String, onBulletin: (String) -> Unit, decree: String, onDecree: (String) -> Unit) {
    Field("URL HTTPS del boletín oficial del operador", bulletin, onBulletin)
    Field("URL del decreto (opcional)", decree, onDecree)
}

@Composable
private fun OverrideTypeChips(type: MarketSessionOverrideType, onType: (MarketSessionOverrideType) -> Unit) {
    ChipRow {
        MarketSessionOverrideType.entries.forEach { option ->
            FilterChip(selected = type == option, onClick = { onType(option) }, label = { Text(option.name) })
        }
    }
}
