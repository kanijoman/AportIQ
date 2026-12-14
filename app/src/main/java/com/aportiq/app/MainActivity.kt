package com.aportiq.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val updateGateway by lazy { PlayUpdateGateway(this) }
    private val updates by lazy { AppUpdateController(updateGateway) }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        updateGateway.listen { lifecycleScope.launch { updates.refresh() } }
        val portfolioViewModel = ViewModelProvider(this)[PortfolioViewModel::class.java]
        setContent {
            AportIqTheme {
                PortfolioScreen(portfolioViewModel, updates)
            }
        }
    }

    // Checked again on every return to the app: Play may have finished a download while it was in the background.
    override fun onResume() {
        super.onResume()
        lifecycleScope.launch { updates.refresh() }
    }

    override fun onDestroy() {
        updateGateway.close()
        super.onDestroy()
    }
}
