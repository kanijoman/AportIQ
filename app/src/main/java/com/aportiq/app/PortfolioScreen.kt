package com.aportiq.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp

/**
 * App shell: header, one tab per flow and the status messages. Each tab owns its own form state, kept
 * across rotation and process death with `rememberSaveable`; the selected tab is saved the same way.
 */
@Composable
fun PortfolioScreen(portfolioViewModel: PortfolioViewModel, updates: AppUpdateController? = null) {
    val commandState by portfolioViewModel.commandState.collectAsState()
    val screenState by portfolioViewModel.screenState.collectAsState()
    var tabIndex by rememberSaveable { mutableIntStateOf(AppTab.PORTFOLIO.ordinal) }
    val tab = AppTab.fromIndex(tabIndex)

    val snackbar = remember { SnackbarHostState() }
    // Results of a command are announced where they are seen, not at the end of a scrolled column (#348).
    LaunchedEffect(commandState.messageSeq) {
        commandState.message?.takeIf { commandState.messageSeq > 0 }?.let {
            snackbar.showSnackbar(it, duration = SnackbarDuration.Long)
        }
    }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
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
            ContextHeader(portfolioViewModel, screenState)
            updates?.let { UpdateBanner(it) }
            when (tab) {
                AppTab.PORTFOLIO -> PortfolioTab(portfolioViewModel, screenState) {
                    tabIndex = AppTab.OPERATIONS.ordinal
                }
                AppTab.OPERATIONS -> OperationsTab(portfolioViewModel, screenState, commandState)
                AppTab.PAPER -> PaperTab(portfolioViewModel, screenState)
                AppTab.RISK -> RiskTab(portfolioViewModel, screenState)
                AppTab.REPORTS -> ReportsTab(portfolioViewModel, screenState)
            }
            screenState.message?.let { StatusMessage(it) }
        }
    }
}
