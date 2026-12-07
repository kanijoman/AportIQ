package com.aportiq.app

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNode
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.data.PortfolioDatabase
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class MainActivityUiFlowTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Before
    fun clearPersistentState() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = PortfolioDatabase.get(context)
        val sql = database.openHelper.writableDatabase
        sql.execSQL("DELETE FROM ledger_events")
        sql.execSQL("DELETE FROM provider_instrument_mappings")
        sql.execSQL("DELETE FROM listings")
        sql.execSQL("DELETE FROM instruments")
        sql.execSQL("DELETE FROM portfolio_broker_accounts")
        sql.execSQL("DELETE FROM broker_accounts")
        sql.execSQL("DELETE FROM portfolios")
        composeRule.waitForIdle()
    }

    @Test
    fun cashOperationsAndTransferCorrectionRemainAvailableThroughTheUi() {
        createPortfolio("UI cash portfolio")

        enter("Importe en EUR", "100")
        click("Registrar operación")
        awaitText("Operación registrada")
        awaitLedgerBalance("EUR: 100")

        click("WITHDRAWAL")
        enter("Importe en EUR", "10")
        click("Registrar operación")
        awaitText("Operación registrada")
        awaitLedgerBalance("EUR: 90")

        enter("Nueva cuenta manual", "Second account")
        click("Añadir cuenta")
        awaitText("Second account")

        click("TRANSFER")
        enter("Importe en EUR", "20")
        click("Transferir entre cuentas")
        awaitText("Transferencia registrada")

        awaitText("TRANSFER_IN")
        click("Corregir")
        awaitText("Corregir transferencia")
        clickWithoutScroll("Cancelar")
        awaitText("TRANSFER_IN")

        click("Corregir")
        clickWithoutScroll("Confirmar corrección")
        awaitText("Corrección de transferencia registrada")
    }

    @Test
    fun listingAwareBuyAndSellUseTheTradingCurrencyAndKeepThePosition() {
        createPortfolio("UI trading portfolio")

        // Fund the execution account in the listing currency before buying.
        enter("Divisa del efectivo (ISO 4217)", "USD")
        enter("Importe en USD", "200")
        click("Registrar operación")
        awaitText("Operación registrada")
        awaitLedgerBalance("USD: 200")

        enter("Nombre del instrumento", "Example equity")
        enter("Tipo (EQUITY, ETC...)", "EQUITY")
        enter("Símbolo local", "ABC")
        enter("MIC", "XNAS")
        enter("Divisa", "USD")
        enter("Zona horaria IANA", "America/New_York")
        enter("Calendario de mercado", "XNAS")
        click("Crear instrumento y listing")
        awaitText("ABC · XNAS · USD")

        click("BUY")
        enter("Cantidad", "2")
        enter("Precio unitario", "50")
        enter("Comisión", "1")
        click("Registrar operación")
        awaitText("Operación registrada")
        awaitLedgerBalance("USD: 99")

        click("SELL")
        enter("Cantidad", "1")
        enter("Precio unitario", "60")
        enter("Comisión", "1")
        click("Registrar operación")
        awaitText("Operación registrada")
        awaitLedgerBalance("USD: 158")
        composeRule.onNodeWithText("USD: 1 uds. · coste medio 50.5", substring = true).assertExists()
    }

    private fun createPortfolio(name: String) {
        enter("Nombre de cartera", name)
        click("Crear cartera")
        awaitText(name)
        // Select the clickable portfolio row, not just its headline text node.
        composeRule.onNode(hasText(name) and hasClickAction())
            .performScrollTo()
            .performClick()
        awaitText("Seleccionada")
        awaitText("Cuentas de la cartera")
    }

    private fun enter(label: String, value: String) {
        composeRule.onNodeWithText(label)
            .performScrollTo()
            .performTextReplacement(value)
    }

    private fun click(label: String) {
        composeRule.onNodeWithText(label)
            .performScrollTo()
            .performClick()
    }

    private fun clickWithoutScroll(label: String) {
        composeRule.onNodeWithText(label).performClick()
    }

    private fun awaitLedgerBalance(balance: String) {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(
                "Efectivo consolidado — $balance",
                substring = true
            ).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun awaitText(value: String) {
        try {
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodesWithText(value, substring = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
        } catch (failure: Throwable) {
            composeRule.onRoot(useUnmergedTree = true).printToLog("MainActivityUiFlowTest")
            throw AssertionError(
                "Timed out waiting for text <$value>. Full Compose semantics tree was printed to the test log.",
                failure
            )
        }
    }
}
