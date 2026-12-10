package com.aportiq.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.ViewModelProvider

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        val portfolioViewModel = ViewModelProvider(this)[PortfolioViewModel::class.java]
        setContent {
            AportIqTheme {
                PortfolioScreen(portfolioViewModel)
            }
        }
    }
}
