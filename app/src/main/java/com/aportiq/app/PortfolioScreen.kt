package com.aportiq.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.aportiq.core.data.BrokerAccountMode

/**
 * App shell: header, one tab per flow and the status messages. Each tab owns its own form state, kept
 * across rotation and process death with `rememberSaveable`; the selected tab is saved the same way.
 */
@Composable
fun PortfolioScreen(portfolioViewModel: PortfolioViewModel) {
    val commandState by portfolioViewModel.commandState.collectAsState()
    val screenState by portfolioViewModel.screenState.collectAsState()
    var tabIndex by rememberSaveable { mutableIntStateOf(AppTab.PORTFOLIO.ordinal) }
    val tab = AppTab.fromIndex(tabIndex)

    Scaffold(
        bottomBar = {
            NavigationBar {
                AppTab.entries.forEach { entry ->
                    NavigationBarItem(
                        selected = entry == tab,
                        onClick = { tabIndex = entry.ordinal },
                        icon = { Text(entry.glyph, modifier = Modifier.clearAndSetSemantics {}) },
                        label = { Text(entry.label) }
                    )
                }
            }
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            PortfolioHeader(screenState)
            when (tab) {
                AppTab.PORTFOLIO -> PortfolioTab(portfolioViewModel, screenState)
                AppTab.OPERATIONS -> OperationsTab(portfolioViewModel, screenState, commandState)
                AppTab.PAPER -> PaperTab(portfolioViewModel, screenState)
                AppTab.RISK -> RiskTab(portfolioViewModel, screenState)
                AppTab.REPORTS -> ReportsTab(portfolioViewModel, screenState)
            }
            screenState.message?.let { StatusMessage(it) }
            commandState.message?.let { StatusMessage(it) }
        }
    }
}

@Composable
private fun PortfolioHeader(screenState: PortfolioScreenState) {
    SectionTitle("AportIQ", style = MaterialTheme.typography.headlineMedium)
    val selected = screenState.selectedPortfolio
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            selected?.let { "${it.name} · ${it.baseCurrency}" } ?: "Sin cartera seleccionada",
            style = MaterialTheme.typography.bodyMedium
        )
        if (selected != null) {
            val paperAccounts = screenState.brokerAccounts.count { it.mode == BrokerAccountMode.PAPER }
            Text(
                if (paperAccounts > 0) "libro REAL · $paperAccounts cuenta(s) paper aparte" else "libro REAL",
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
    if (screenState.killSwitchActive) {
        StaleDataNotice("Interruptor de emergencia ACTIVO: se rechaza toda propuesta paper (pestaña Riesgo).")
    }
}
