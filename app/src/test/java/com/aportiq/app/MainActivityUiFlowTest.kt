package com.aportiq.app

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.aportiq.core.data.LedgerEventEntity
import com.aportiq.core.data.PortfolioDatabase
import com.aportiq.core.domain.AccountAttribution
import com.aportiq.core.domain.LedgerEvent
import com.aportiq.core.domain.LedgerProjector
import com.aportiq.core.domain.LedgerType
import java.math.BigDecimal
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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

        val persisted = persistedEvents("UI cash portfolio")
        assertEquals(
            listOf("DEPOSIT", "WITHDRAWAL", "TRANSFER_OUT", "TRANSFER_IN", "TRANSFER_OUT", "TRANSFER_IN"),
            persisted.map { it.type }
        )
        val originalTransfer = persisted.filter { it.transferId != null && it.reversesTransferId == null }
        val correction = persisted.filter { it.reversesTransferId != null }
        assertEquals(2, originalTransfer.size)
        assertEquals(2, correction.size)
        assertEquals(
            originalTransfer.map { it.transferId }.distinct().single(),
            correction.map { it.reversesTransferId }.distinct().single()
        )

        val projection = persisted.toProjection()
        assertMoney("90", projection.consolidated.cashByCurrency.getValue("EUR"))
        val sourceAccountId = persisted.first { it.type == "DEPOSIT" }.brokerAccountId!!
        val targetAccountId = originalTransfer.single { it.type == "TRANSFER_IN" }.brokerAccountId!!
        assertMoney("90", projection.accounts.getValue(sourceAccountId).cashByCurrency.getValue("EUR"))
        assertMoney("0", projection.accounts.getValue(targetAccountId).cashByCurrency.getValue("EUR"))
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

        val persisted = persistedEvents("UI trading portfolio")
        assertEquals(listOf("DEPOSIT", "BUY", "SELL"), persisted.map { it.type })
        val deposit = persisted.single { it.type == "DEPOSIT" }
        val buy = persisted.single { it.type == "BUY" }
        val sell = persisted.single { it.type == "SELL" }
        assertEquals("USD", deposit.currency)
        assertEquals("USD", buy.currency)
        assertEquals("USD", sell.currency)
        assertEquals(deposit.brokerAccountId, buy.brokerAccountId)
        assertEquals(buy.brokerAccountId, sell.brokerAccountId)
        assertEquals(buy.instrumentId, sell.instrumentId)
        assertEquals(buy.listingId, sell.listingId)
        val listingSymbol = runBlocking {
            PortfolioDatabase.get(ApplicationProvider.getApplicationContext<Context>())
                .portfolioDao()
                .getListing(buy.listingId!!)?.localSymbol
        }
        assertEquals("ABC", listingSymbol)
        assertMoney("-101", BigDecimal(buy.cashAmount))
        assertMoney("59", BigDecimal(sell.cashAmount))

        val projection = persisted.toProjection()
        assertMoney("158", projection.consolidated.cashByCurrency.getValue("USD"))
        val position = projection.consolidated.positions.values.single()
        assertEquals(buy.instrumentId, position.instrumentId)
        assertEquals(buy.listingId, position.listingId)
        assertMoney("1", position.quantity)
        assertMoney("50.5", position.averageCost)

        // A failed follow-up BUY must not leave a ledger row or alter the projection.
        click("BUY")
        enter("Cantidad", "4")
        enter("Precio unitario", "50")
        enter("Comisión", "1")
        click("Registrar operación")
        awaitText("Insufficient cash")
        val afterRejectedBuy = persistedEvents("UI trading portfolio")
        assertEquals(persisted.map { it.id }, afterRejectedBuy.map { it.id })
        assertMoney("158", afterRejectedBuy.toProjection().consolidated.cashByCurrency.getValue("USD"))
        assertMoney("1", afterRejectedBuy.toProjection().consolidated.positions.values.single().quantity)
    }

    @Test
    fun rejectsCrossAccountBuyUnfundedSellAndOverdrawnWithdrawalWithoutPartialPersistence() {
        createPortfolio("UI rejected operations portfolio")

        enter("Nueva cuenta manual", "Secondary")
        click("Añadir cuenta")
        awaitText("Cuenta Secondary creada")

        // Fund only the Manual account, in two currencies.
        clickFirst("Manual")
        enter("Divisa del efectivo (ISO 4217)", "USD")
        enter("Importe en USD", "200")
        click("Registrar operación")
        awaitLedgerEventCount("UI rejected operations portfolio", 1)

        enter("Divisa del efectivo (ISO 4217)", "EUR")
        enter("Importe en EUR", "10")
        click("Registrar operación")
        awaitLedgerEventCount("UI rejected operations portfolio", 2)

        val fundedLedger = persistedEvents("UI rejected operations portfolio")
        assertEquals(listOf("DEPOSIT", "DEPOSIT"), fundedLedger.map { it.type })
        assertMoney("200", fundedLedger.toProjection().consolidated.cashByCurrency.getValue("USD"))
        assertMoney("10", fundedLedger.toProjection().consolidated.cashByCurrency.getValue("EUR"))

        // A withdrawal beyond the EUR balance must not append a ledger row.
        click("WITHDRAWAL")
        enter("Importe en EUR", "11")
        click("Registrar operación")
        awaitText("Insufficient cash for withdrawal")
        assertEquals(fundedLedger.map { it.id }, persistedEvents("UI rejected operations portfolio").map { it.id })

        // Create a USD listing, then try to buy it from a different, unfunded account.
        enter("Nombre del instrumento", "Rejected-flow equity")
        enter("Tipo (EQUITY, ETC...)", "EQUITY")
        enter("Símbolo local", "RJF")
        enter("MIC", "XNAS")
        enter("Divisa", "USD")
        enter("Zona horaria IANA", "America/New_York")
        enter("Calendario de mercado", "XNAS")
        click("Crear instrumento y listing")
        awaitText("RJF · XNAS · USD")

        clickFirst("Secondary")
        click("BUY")
        enter("Cantidad", "1")
        enter("Precio unitario", "50")
        enter("Comisión", "0")
        click("Registrar operación")
        awaitText("Insufficient cash")
        assertEquals(fundedLedger.map { it.id }, persistedEvents("UI rejected operations portfolio").map { it.id })

        // The funded account still owns no units, so a SELL must also be rejected.
        clickFirst("Manual")
        click("SELL")
        enter("Cantidad", "1")
        enter("Precio unitario", "50")
        enter("Comisión", "0")
        click("Registrar operación")
        awaitText("Cannot sell an unowned instrument listing")
        val finalLedger = persistedEvents("UI rejected operations portfolio")
        assertEquals(fundedLedger.map { it.id }, finalLedger.map { it.id })
        val finalProjection = finalLedger.toProjection()
        assertMoney("200", finalProjection.consolidated.cashByCurrency.getValue("USD"))
        assertMoney("10", finalProjection.consolidated.cashByCurrency.getValue("EUR"))
        assertEquals(0, finalProjection.consolidated.positions.size)
        assertMoney("200", finalProjection.accounts.values
            .single { it.cashByCurrency.containsKey("USD") }.cashByCurrency.getValue("USD"))
    }

    private fun createPortfolio(name: String) {
        enter("Nombre de cartera", name)
        click("Crear cartera")
        // The name can still be present in the input while creation is in flight.
        // Wait for the actual clickable row, then click it directly: scrolling a
        // LazyColumn item between lookup and click made the semantics node unstable.
        val portfolioRow = hasText(name) and hasClickAction()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNode(portfolioRow).fetchSemanticsNode() }.isSuccess
        }
        composeRule.onNode(portfolioRow).performClick()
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

    private fun clickFirst(label: String) {
        composeRule.onAllNodesWithText(label)
            .get(0)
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

    private fun awaitLedgerEventCount(portfolioName: String, expectedCount: Int) {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            persistedEvents(portfolioName).size == expectedCount
        }
    }

    private fun persistedEvents(portfolioName: String): List<LedgerEventEntity> = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dao = PortfolioDatabase.get(context).portfolioDao()
        val portfolio = dao.observePortfolios().first().single { it.name == portfolioName }
        dao.getLedgerEvents(portfolio.id)
    }

    private fun List<LedgerEventEntity>.toProjection() = LedgerProjector.projectDetailed(
        map { row ->
            LedgerEvent(
                type = LedgerType.valueOf(row.type),
                currency = row.currency,
                cashAmount = BigDecimal(row.cashAmount),
                instrumentId = row.instrumentId,
                quantity = BigDecimal(row.quantity),
                unitPrice = BigDecimal(row.unitPrice),
                fee = BigDecimal(row.fee),
                occurredAtEpochMillis = row.occurredAtEpochMillis,
                id = row.id,
                reversesEventId = row.reversesEventId,
                brokerAccountId = row.brokerAccountId,
                accountAttribution = AccountAttribution.valueOf(row.accountAttribution),
                transferId = row.transferId,
                reversesTransferId = row.reversesTransferId,
                listingId = row.listingId
            )
        }
    )

    private fun assertMoney(expected: String, actual: BigDecimal) {
        assertEquals(0, BigDecimal(expected).compareTo(actual))
    }

    private fun awaitText(value: String) {
        try {
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodesWithText(value, substring = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
        } catch (failure: Throwable) {
            val root = composeRule.onRoot(useUnmergedTree = true).fetchSemanticsNode()
            fun dump(node: androidx.compose.ui.test.SemanticsNode, depth: Int): String =
                buildString {
                    append("  ".repeat(depth))
                    append(node.config)
                    append(" bounds=")
                    append(node.boundsInRoot)
                    append('\n')
                    node.children.forEach { append(dump(it, depth + 1)) }
                }
            val tree = dump(root, 0)
            throw AssertionError(
                "Timed out waiting for text <$value>. Compose semantics tree (unmerged):\n$tree",
                failure
            )
        }
    }
}
