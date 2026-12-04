package com.aportiq.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.aportiq.core.data.PortfolioDatabase
import com.aportiq.core.data.PortfolioRepository
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repository = PortfolioRepository(PortfolioDatabase.get(this).portfolioDao())
        setContent {
            MaterialTheme {
                var name by remember { mutableStateOf("") }
                var currency by remember { mutableStateOf("EUR") }
                var portfolios by remember { mutableStateOf(emptyList<com.aportiq.core.data.PortfolioEntity>()) }
                LaunchedEffect(Unit) { repository.observePortfolios().collect { portfolios = it } }
                Scaffold { padding ->
                    Column(Modifier.fillMaxSize().padding(padding).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("AportIQ", style = MaterialTheme.typography.headlineMedium)
                        Text("Foundation 0.1 · Carteras")
                        OutlinedTextField(name, { name = it }, label = { Text("Nombre de cartera") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(currency, { currency = it.uppercase().take(3) }, label = { Text("Moneda base (ISO 4217)") }, modifier = Modifier.fillMaxWidth())
                        Button(onClick = {
                            lifecycleScope.launch { repository.createPortfolio(name, currency); name = "" }
                        }, enabled = name.isNotBlank() && currency.matches(Regex("[A-Z]{3}"))) { Text("Crear cartera") }
                        HorizontalDivider()
                        Text("Carteras existentes", style = MaterialTheme.typography.titleMedium)
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(portfolios, key = { it.id }) { portfolio ->
                                ListItem(headlineContent = { Text(portfolio.name) }, supportingContent = { Text("Moneda base: ${portfolio.baseCurrency}") })
                            }
                        }
                    }
                }
            }
        }
    }
}
