package com.aportiq.app

import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable

@Composable
fun RiskTab(portfolioViewModel: PortfolioViewModel, screenState: PortfolioScreenState) {
    if (screenState.selectedPortfolio == null) {
        NoPortfolioSelected()
        return
    }
    RiskProfileSection(
        screenState.riskProfileForm,
        screenState.riskProfileSummary,
        portfolioViewModel::saveRiskProfile,
        screenState.killSwitchActive,
        portfolioViewModel::setKillSwitch
    )
    HorizontalDivider()
    DataCard("Riesgo y concentración") {
        Text(screenState.riskReportSummary, style = MaterialTheme.typography.bodyMedium)
    }
}
