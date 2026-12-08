package com.aportiq.app

import android.app.Application
import android.content.Intent
import android.content.ClipData
import androidx.core.content.FileProvider
import java.io.File
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aportiq.core.data.BrokerAccountEntity
import com.aportiq.core.data.InstrumentEntity
import com.aportiq.core.data.LedgerEventEntity
import com.aportiq.core.data.ListingEntity
import com.aportiq.core.data.PortfolioDatabase
import com.aportiq.core.data.PortfolioEntity
import com.aportiq.core.data.PortfolioRepository
import com.aportiq.core.data.PaperTradingRepository
import com.aportiq.core.data.PaperOrderProposalEntity
import com.aportiq.core.data.PaperOrderRecordEntity
import com.aportiq.core.data.PaperExecutionRecordEntity
import com.aportiq.core.data.PortfolioValuationSnapshotProvenance
import com.aportiq.core.data.EodhdMarketPriceProvider
import com.aportiq.core.data.EodhdPaperQuoteProvider
import com.aportiq.core.data.EodhdPaperSessionCalendar
import com.aportiq.core.data.PaperQuoteTarget
import com.aportiq.core.data.EodhdMarketPriceSyncUseCase
import com.aportiq.core.data.MarketPriceObservationDatabase
import com.aportiq.core.data.MarketPriceObservationRepository
import com.aportiq.core.data.MarketSessionOverrideRepository
import com.aportiq.core.domain.AccountAttribution
import com.aportiq.core.domain.AssetClass
import com.aportiq.core.domain.ASSET_CLASS_TAXONOMY_VERSION
import com.aportiq.core.domain.ClassificationVerificationMethod
import com.aportiq.core.domain.VerifiedAssetClassification
import com.aportiq.core.domain.InstrumentReference
import com.aportiq.core.domain.LedgerEvent
import com.aportiq.core.domain.LedgerProjector
import com.aportiq.core.domain.LedgerType
import com.aportiq.core.domain.BrokerOrderRequest
import com.aportiq.core.domain.BrokerOrderSubmission
import com.aportiq.core.domain.BrokerCancellationResult
import com.aportiq.core.domain.PaperExecutionPolicy
import com.aportiq.core.domain.BrokerOrderSide
import com.aportiq.core.domain.BrokerOrderType
import com.aportiq.core.domain.BrokerTimeInForce
import com.aportiq.core.domain.MarketPriceBasis
import com.aportiq.core.domain.MarketPriceObservation
import com.aportiq.core.domain.MarketSessionOverrideType
import com.aportiq.core.domain.PortfolioMarketValuationCalculator
import com.aportiq.core.domain.PortfolioRiskReportBuilder
import com.aportiq.core.domain.PortfolioRiskReport
import com.aportiq.core.domain.PortfolioValuation
import com.aportiq.core.domain.PortfolioPeriodicReportInput
import com.aportiq.core.domain.PortfolioPeriodicReportCalculator
import com.aportiq.core.domain.PortfolioPeriodicReportCollectionCalculator
import com.aportiq.core.domain.PortfolioPeriodicReportCsvExporter
import com.aportiq.core.domain.ProviderInstrumentMapping
import com.aportiq.core.domain.ProviderMappingStatus
import com.aportiq.core.domain.Listing
import com.aportiq.core.domain.ListingStatus
import java.math.BigDecimal
import java.util.UUID
import java.time.LocalDate
import java.time.LocalTime
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class PortfolioCommandState(
    val message: String? = null,
    val ledgerRevision: Int = 0
)

data class PortfolioScreenState(
    val portfolios: List<PortfolioEntity> = emptyList(),
    val selectedPortfolio: PortfolioEntity? = null,
    val brokerAccounts: List<BrokerAccountEntity> = emptyList(),
    val selectedAccountId: String? = null,
    val operationAccountId: String? = null,
    val transferSourceAccountId: String? = null,
    val transferTargetAccountId: String? = null,
    val instruments: List<InstrumentEntity> = emptyList(),
    val selectedInstrumentId: String? = null,
    val listings: List<ListingEntity> = emptyList(),
    val selectedListingId: String? = null,
    val ledgerSummary: String = "Selecciona una cartera para consultar su libro.",
    val accountLedgerSummary: String = "Selecciona una cuenta para consultar sus movimientos.",
    val correctableTransfers: List<Pair<LedgerEventEntity, LedgerEventEntity>> = emptyList(),
    val marketValuationSummary: String = "Sin valoración de mercado disponible.",
    val riskReportSummary: String = "Histórico de riesgo todavía no disponible.",
    val periodicReportSummary: String = "Genera un informe para exportar la evolución y los movimientos.",
    val periodicReportCsv: String? = null,
    val assetClassSelection: String = AssetClass.EQUITY.name,
    val assetClassificationSummary: String = "Sin clasificación verificada.",
    val marketDataStatus: String = "Configura EODHD para sincronizar precios.",
    val eodhdSyncInProgress: Boolean = false,
    val eodhdTokenConfigured: Boolean = false,
    val paperProposals: List<PaperOrderProposalEntity> = emptyList(),
    val paperOrders: List<PaperOrderRecordEntity> = emptyList(),
    val paperExecutions: List<PaperExecutionRecordEntity> = emptyList(),
    val paperQuoteSummary: String = "Cotización paper todavía no consultada.",
    val paperQuoteInProgress: Boolean = false,
    val paperQuoteListingId: String? = null,
    val paperPolicyConfigured: Boolean = false,
    val paperPolicySummary: String = "Configura antigüedad, slippage y comisiones antes de aprobar o ejecutar.",
    val paperMaxQuoteAgeMinutes: String = "20",
    val paperSlippageBps: String = "10",
    val paperFixedFee: String = "",
    val paperProportionalFeeRate: String = "",
    val paperExecutionInProgress: Boolean = false,
    val paperExecutionSummary: String = "No se han ejecutado propuestas paper.",
    val message: String? = null
) {
    fun selectingPortfolio(portfolio: PortfolioEntity?): PortfolioScreenState = copy(
        selectedPortfolio = portfolio,
        selectedAccountId = null,
        brokerAccounts = emptyList(),
        operationAccountId = null,
        transferSourceAccountId = null,
        transferTargetAccountId = null,
        ledgerSummary = if (portfolio == null) "Selecciona una cartera para consultar su libro." else "Cargando libro contable…",
        accountLedgerSummary = "Selecciona una cuenta para consultar sus movimientos.",
        correctableTransfers = emptyList(),
        marketValuationSummary = "Sin valoración de mercado disponible para esta cartera.",
        riskReportSummary = "Cargando histórico de riesgo…",
        periodicReportSummary = "Genera un informe para esta cartera.",
        periodicReportCsv = null,
        paperProposals = emptyList(),
        paperOrders = emptyList(),
        paperExecutions = emptyList(),
        paperQuoteSummary = "Cotización paper todavía no consultada.",
        paperQuoteInProgress = false,
        paperQuoteListingId = null,
        paperExecutionInProgress = false,
        paperExecutionSummary = "No se han ejecutado propuestas paper."
    )

    fun selectingInstrument(instrumentId: String?): PortfolioScreenState = copy(
        selectedInstrumentId = instrumentId,
        selectedListingId = null,
        listings = emptyList(),
        assetClassSelection = AssetClass.EQUITY.name,
        assetClassificationSummary = if (instrumentId == null) "Selecciona un instrumento para clasificarlo." else "Consultando clasificación verificada…",
        paperQuoteSummary = "Selecciona un listing para consultar su bid/ask.",
        paperQuoteInProgress = false,
        paperQuoteListingId = null
    )

    fun selectingAccount(accountId: String?): PortfolioScreenState = copy(selectedAccountId = accountId)
}

data class RegisterListingRequest(
    val instrumentName: String,
    val instrumentType: String,
    val mic: String,
    val localSymbol: String,
    val tradingCurrency: String,
    val timezone: String,
    val calendarId: String
)

private val OPEN_PAPER_ORDER_STATUSES = setOf("ACCEPTED", "PARTIALLY_FILLED")

class PortfolioViewModel(application: Application) : AndroidViewModel(application) {
    private val portfolioDatabase = PortfolioDatabase.get(application)
    private val repository = PortfolioRepository(portfolioDatabase.portfolioDao())
    private val paperTradingRepository = PaperTradingRepository(portfolioDatabase.portfolioDao())
    private val paperBrokerPersistence = PaperBrokerPersistence(paperTradingRepository)
    private val paperQuoteSource = MutablePaperMarketDataSource()
    private val paperExecutionPolicyStore = PaperExecutionPolicyStore(application)
    private var lastPaperQuoteTarget: PaperQuoteTarget? = null
    private val snapshotDao = portfolioDatabase.portfolioValuationSnapshotDao()
    private val marketPriceDatabase = MarketPriceObservationDatabase.get(application)
    private val marketPriceRepository = MarketPriceObservationRepository(marketPriceDatabase.marketPriceObservationDao())
    private val sessionOverrideRepository = MarketSessionOverrideRepository(marketPriceDatabase.marketSessionOverrideDao())
    private val credentialStore = EodhdCredentialStore(application)
    private val marketPriceSyncStatusStore = EodhdMarketPriceSyncStatusStore(application)
    private val operationUseCase = PortfolioOperationUseCase(
        object : PortfolioOperationGateway {
            override suspend fun appendEvent(event: LedgerEventEntity) = repository.appendEvent(event)
            override suspend fun appendTransfer(outgoing: LedgerEventEntity, incoming: LedgerEventEntity) =
                repository.appendTransfer(outgoing, incoming)
        }
    )

    private val mutableCommandState = MutableStateFlow(PortfolioCommandState())
    val commandState: StateFlow<PortfolioCommandState> = mutableCommandState.asStateFlow()
    private val mutableScreenState = MutableStateFlow(PortfolioScreenState())
    val screenState: StateFlow<PortfolioScreenState> = mutableScreenState.asStateFlow()
    private var ledgerRefreshToken = 0L

    init {
        val syncStatus = runCatching { marketPriceSyncStatusStore.read().toDisplayText() }
            .getOrDefault("No se pudo leer el estado de sincronización EODHD.")
        val savedPaperPolicy = runCatching { paperExecutionPolicyStore.read() }.getOrNull()
        mutableScreenState.value = mutableScreenState.value.copy(
            eodhdTokenConfigured = runCatching { !credentialStore.read().isNullOrBlank() }.getOrDefault(false),
            marketDataStatus = syncStatus,
            paperPolicyConfigured = savedPaperPolicy != null,
            paperPolicySummary = savedPaperPolicy?.let {
                "Política guardada · edad máx. ${it.maxQuoteAgeMillis / 60_000L} min · slippage ${it.slippageBps} bps · comisión fija ${it.fixedFee} · tasa ${it.proportionalFeeRate}"
            } ?: "Política pendiente: introduce comisiones (0 permitido) y guarda los supuestos.",
            paperMaxQuoteAgeMinutes = savedPaperPolicy?.maxQuoteAgeMillis?.div(60_000L)?.toString() ?: "20",
            paperSlippageBps = savedPaperPolicy?.slippageBps?.toPlainString() ?: "10",
            paperFixedFee = savedPaperPolicy?.fixedFee?.toPlainString() ?: "",
            paperProportionalFeeRate = savedPaperPolicy?.proportionalFeeRate?.toPlainString() ?: ""
        )
        viewModelScope.launch {
            repository.observePortfolios().collect { portfolios ->
                mutableScreenState.value = mutableScreenState.value.copy(portfolios = portfolios)
            }
        }
        viewModelScope.launch {
            try {
                val instruments = repository.instruments()
                mutableScreenState.value = mutableScreenState.value.copy(instruments = instruments)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                publishScreenError(failure, "No se pudieron cargar los instrumentos")
            }
        }
    }

    fun selectPortfolio(portfolio: PortfolioEntity?) {
        if (mutableScreenState.value.paperExecutionInProgress) return
        lastPaperQuoteTarget = null
        paperQuoteSource.clearAll()
        mutableScreenState.value = mutableScreenState.value.selectingPortfolio(portfolio)
        if (portfolio == null) return
        viewModelScope.launch {
            try {
                val manualId = repository.ensureManualBrokerAccount(portfolio.id)
                val accounts = repository.brokerAccounts(portfolio.id)
                if (mutableScreenState.value.selectedPortfolio?.id != portfolio.id) return@launch
                val currentOperationId = mutableScreenState.value.operationAccountId
                val operationId = currentOperationId?.takeIf { id -> accounts.any { it.id == id } } ?: manualId
                mutableScreenState.value = mutableScreenState.value.copy(
                    brokerAccounts = accounts,
                    operationAccountId = operationId,
                    transferSourceAccountId = operationId,
                    transferTargetAccountId = accounts.firstOrNull { it.id != operationId }?.id
                )
                refreshLedger(portfolio.id)
                refreshPaperTrading(portfolio.id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                publishScreenError(failure, "No se pudieron cargar las cuentas de la cartera")
            }
        }
    }

    fun savePaperExecutionPolicy(
        maxQuoteAgeMinutes: String,
        slippageBps: String,
        fixedFee: String,
        proportionalFeeRate: String
    ) {
        if (mutableScreenState.value.paperExecutionInProgress) return
        try {
            val minutes = maxQuoteAgeMinutes.trim().toLong()
            require(minutes in 1L..20L) { "La antigüedad máxima debe estar entre 1 y 20 minutos para cotizaciones retrasadas" }
            val policy = PaperExecutionPolicy(
                maxQuoteAgeMillis = Math.multiplyExact(minutes, 60_000L),
                slippageBps = BigDecimal(slippageBps.trim()),
                fixedFee = BigDecimal(fixedFee.trim()),
                proportionalFeeRate = BigDecimal(proportionalFeeRate.trim())
            )
            paperExecutionPolicyStore.save(policy)
            mutableScreenState.value = mutableScreenState.value.copy(
                paperPolicyConfigured = true,
                paperPolicySummary = "Política guardada · edad máx. ${minutes} min · slippage ${policy.slippageBps} bps · comisión fija ${policy.fixedFee} · tasa ${policy.proportionalFeeRate}",
                paperMaxQuoteAgeMinutes = minutes.toString(),
                paperSlippageBps = policy.slippageBps.toPlainString(),
                paperFixedFee = policy.fixedFee.toPlainString(),
                paperProportionalFeeRate = policy.proportionalFeeRate.toPlainString()
            )
            publishMessage("Política de ejecución paper guardada")
        } catch (failure: Exception) {
            publishScreenError(failure, "No se pudo guardar la política paper")
        }
    }

    fun createPaperProposal(
        side: BrokerOrderSide,
        orderType: BrokerOrderType,
        quantityText: String,
        limitPriceText: String?
    ) {
        val state = mutableScreenState.value
        val portfolio = state.selectedPortfolio ?: return
        val accountId = state.operationAccountId ?: return
        val instrumentId = state.selectedInstrumentId ?: return
        val listingId = state.selectedListingId ?: return
        viewModelScope.launch {
            try {
                val quantity = BigDecimal(quantityText.trim())
                val limitPrice = limitPriceText?.trim()?.takeIf { it.isNotBlank() }?.let(::BigDecimal)
                require(orderType != BrokerOrderType.LIMIT || (limitPrice?.signum() ?: 0) > 0) {
                    "Una orden LIMIT necesita un precio límite positivo"
                }
                require(orderType == BrokerOrderType.LIMIT || limitPrice == null) {
                    "El precio límite solo aplica a órdenes LIMIT"
                }
                val listing = state.listings.single { it.id == listingId }
                val request = BrokerOrderRequest(
                    clientOrderId = UUID.randomUUID().toString(),
                    accountId = accountId,
                    instrumentId = instrumentId,
                    side = side,
                    orderType = orderType,
                    quantity = quantity,
                    limitPrice = limitPrice,
                    currency = listing.tradingCurrency,
                    timeInForce = BrokerTimeInForce.GOOD_TIL_CANCELLED
                )
                paperTradingRepository.proposeOrder(
                    portfolioId = portfolio.id,
                    accountId = accountId,
                    instrumentId = instrumentId,
                    listingId = listingId,
                    requestPayload = PaperBrokerStateCodec.encodeRequestPayload(request),
                    nowEpochMillis = System.currentTimeMillis()
                )
                refreshPaperTrading(portfolio.id)
                publishMessage("Propuesta paper creada; todavía no se ha enviado ninguna orden.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                publishScreenError(failure, "No se pudo crear la propuesta paper")
            }
        }
    }

    fun approvePaperProposal(proposalId: String) {
        val state = mutableScreenState.value
        if (state.paperExecutionInProgress) return
        val portfolio = state.selectedPortfolio ?: return
        val proposal = state.paperProposals.singleOrNull { it.id == proposalId } ?: return
        viewModelScope.launch {
            try {
                require(proposal.portfolioId == portfolio.id && proposal.brokerAccountId == state.operationAccountId) {
                    "Selecciona la cartera y cuenta propietarias de la propuesta"
                }
                val policy = paperExecutionPolicyStore.read()
                    ?: throw IllegalStateException("Guarda primero la política de slippage y comisiones")
                require(lastPaperQuoteTarget?.listingId == proposal.listingId &&
                    state.paperQuoteListingId == proposal.listingId
                ) { "Consulta el bid/ask del listing de esta propuesta antes de aprobarla" }
                val quote = paperQuoteSource.quoteFor(proposal.instrumentId)
                    ?: throw IllegalStateException("No hay una cotización bid/ask disponible")
                val now = System.currentTimeMillis()
                require(quote.sessionOpen && quote.sessionClosesAtEpochMillis > now) {
                    "La sesión de mercado está cerrada"
                }
                require(now >= quote.bidObservedAtEpochMillis && now >= quote.askObservedAtEpochMillis &&
                    now - quote.bidObservedAtEpochMillis <= policy.maxQuoteAgeMillis &&
                    now - quote.askObservedAtEpochMillis <= policy.maxQuoteAgeMillis
                ) { "La cotización ha caducado; actualízala antes de aprobar" }
                val quoteTarget = requireNotNull(lastPaperQuoteTarget) { "Actualiza el mapping y la cotización del listing" }
                val quotePayload = PaperQuoteApprovalCodec.encode(quoteTarget, quote, policy)
                paperTradingRepository.approveProposal(
                    proposalId = proposalId,
                    approver = "local-user",
                    nowEpochMillis = now,
                    approvedQuotePayload = quotePayload,
                    note = "Aprobación explícita de orden y cotización EODHD retrasada"
                )
                refreshPaperTrading(portfolio.id)
                publishMessage("Propuesta y cotización aprobadas. Aún no se ha enviado al simulador.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                publishScreenError(failure, "No se pudo aprobar la propuesta")
            }
        }
    }

    /**
     * Executes only proposals approved against the exact current quote and
     * cost policy. All quotes are refreshed and compared before any submission
     * starts, so a changed market snapshot requires renewed human approval.
     */
    fun executeApprovedPaperProposals() {
        val state = mutableScreenState.value
        val portfolio = state.selectedPortfolio ?: return
        val accountId = state.operationAccountId ?: return
        val token = runCatching { credentialStore.read() }.getOrNull()
        if (token.isNullOrBlank()) {
            publishScreenError(IllegalStateException("Configura el token EODHD"), "Configura el token EODHD")
            return
        }
        val policy = paperExecutionPolicyStore.read()
        if (policy == null) {
            publishScreenError(IllegalStateException("Guarda primero la política paper"), "Configura los costes paper")
            return
        }
        mutableScreenState.value = state.copy(
            paperExecutionInProgress = true,
            paperExecutionSummary = "Validando cotizaciones aprobadas antes de enviar al simulador…"
        )
        viewModelScope.launch {
            try {
                data class PreparedProposal(
                    val proposal: PaperOrderProposalEntity,
                    val listing: ListingEntity,
                    val request: BrokerOrderRequest,
                    val target: PaperQuoteTarget
                )

                val existingOrderProposalIds = paperTradingRepository.ordersForPortfolio(portfolio.id)
                    .map { it.proposalId }
                    .toSet()
                val approved = paperTradingRepository.proposalsForPortfolio(portfolio.id).filter {
                    it.brokerAccountId == accountId && it.status == "APPROVED" &&
                        it.id !in existingOrderProposalIds
                }
                require(approved.isNotEmpty()) { "No hay propuestas aprobadas para la cuenta seleccionada" }

                val now = System.currentTimeMillis()
                val prepared = approved.map { proposal ->
                    val listing = repository.listingsForInstrument(proposal.instrumentId)
                        .singleOrNull { it.id == proposal.listingId && it.status == ListingStatus.ACTIVE.name }
                        ?: throw IllegalStateException("La propuesta no tiene un listing activo verificable")
                    val mappings = repository.providerMappingsForListing(listing.id).filter { mapping ->
                        mapping.providerId == "EODHD" &&
                            mapping.status == ProviderMappingStatus.VERIFIED.name &&
                            mapping.verifiedAtEpochMillis != null &&
                            (mapping.validFromEpochMillis?.let { it <= now } ?: true) &&
                            (mapping.validToEpochMillis?.let { now < it } ?: true)
                    }
                    require(mappings.size == 1) { "Cada listing necesita un único mapping EODHD verificado y vigente" }
                    val mapping = mappings.single()
                    val request = PaperBrokerStateCodec.decodeRequestPayload(proposal.requestPayload)
                    require(request.accountId == accountId &&
                        request.instrumentId == proposal.instrumentId &&
                        request.currency == listing.tradingCurrency
                    ) { "El payload de la propuesta no coincide con la cuenta, instrumento o divisa" }
                    PreparedProposal(
                        proposal = proposal,
                        listing = listing,
                        request = request,
                        target = PaperQuoteTarget(
                            listingId = listing.id,
                            instrumentId = listing.instrumentId,
                            mic = listing.mic,
                            tradingCurrency = listing.tradingCurrency,
                            providerSymbol = mapping.providerSymbol,
                            providerExchange = mapping.providerExchange.orEmpty(),
                            timezone = listing.timezone
                        )
                    )
                }
                require(prepared.map { it.listing.tradingCurrency }.distinct().size == 1) {
                    "Una sesión paper solo puede ejecutar una divisa por cuenta"
                }
                require(prepared.groupBy { it.proposal.instrumentId }.values.all { group ->
                    group.map { it.proposal.listingId }.distinct().size == 1
                }) {
                    "La cuenta tiene propuestas del mismo instrumento en listings distintos; ejecución bloqueada"
                }

                val calendar = EodhdPaperSessionCalendar(
                    apiToken = token,
                    sessionOverrideLookup = { mic, date ->
                        sessionOverrideRepository.findLatest(mic, date)
                    }
                )
                val quoteProvider = EodhdPaperQuoteProvider(
                    apiToken = token,
                    maxQuoteAgeMillis = policy.maxQuoteAgeMillis,
                    sessionWindowLookup = calendar::sessionWindow
                )
                val quotesByListing = mutableMapOf<String, Pair<com.aportiq.core.domain.PaperMarketQuote, String>>()
                prepared.distinctBy { it.listing.id }.forEach { item ->
                    val quote = quoteProvider.fetch(item.target)
                        ?: throw IllegalStateException("EODHD no ha resuelto bid/ask para ${item.listing.localSymbol}")
                    val checkedAt = System.currentTimeMillis()
                    require(quote.sessionOpen && quote.sessionClosesAtEpochMillis > checkedAt) {
                        "La sesión de ${item.listing.localSymbol} está cerrada"
                    }
                    require(checkedAt >= quote.bidObservedAtEpochMillis &&
                        checkedAt >= quote.askObservedAtEpochMillis &&
                        checkedAt - quote.bidObservedAtEpochMillis <= policy.maxQuoteAgeMillis &&
                        checkedAt - quote.askObservedAtEpochMillis <= policy.maxQuoteAgeMillis
                    ) { "La cotización de ${item.listing.localSymbol} ha caducado" }
                    val payload = PaperQuoteApprovalCodec.encode(item.target, quote, policy)
                    val proposalsForListing = prepared.filter { it.listing.id == item.listing.id }
                    require(proposalsForListing.all { it.proposal.approvedQuotePayload == payload }) {
                        "La cotización o la política de costes cambió para ${item.listing.localSymbol}; vuelve a consultarla y aprobarla"
                    }
                    quotesByListing[item.listing.id] = quote to payload
                }

                quotesByListing.values.forEach { (quote, _) -> paperQuoteSource.update(quote) }
                val runtime = PaperTradingRuntime(
                    portfolioRepository = repository,
                    paperTradingRepository = paperTradingRepository,
                    persistence = paperBrokerPersistence,
                    marketDataSource = paperQuoteSource,
                    policy = policy,
                    supportedMarkets = setOf("XNAS", "XNYS")
                )
                val currency = prepared.first().listing.tradingCurrency
                val session = runtime.sessionFor(portfolio.id, accountId, currency)
                var accepted = 0
                var rejected = 0
                prepared.forEach { item ->
                    when (session.submitApprovedProposal(item.proposal.id, item.target, item.request)) {
                        is BrokerOrderSubmission.Accepted -> accepted++
                        is BrokerOrderSubmission.Rejected -> rejected++
                        is BrokerOrderSubmission.Unknown -> throw IllegalStateException(
                            "Resultado de envío desconocido para ${item.proposal.id}; detener el lote y reconciliar antes de reintentar"
                        )
                    }
                }
                refreshPaperTrading(portfolio.id)
                val summary = "PaperBroker · aceptadas: $accepted · rechazadas: $rejected · divisa: $currency"
                mutableScreenState.value = mutableScreenState.value.copy(paperExecutionSummary = summary)
                publishMessage("Lote paper procesado: $accepted aceptadas, $rejected rechazadas")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                runCatching { refreshPaperTrading(portfolio.id) }
                mutableScreenState.value = mutableScreenState.value.copy(
                    paperExecutionSummary = "Ejecución bloqueada: ${failure.message ?: failure.javaClass.simpleName}"
                )
                publishScreenError(failure, "No se pudo ejecutar el lote paper")
            } finally {
                if (mutableScreenState.value.selectedPortfolio?.id == portfolio.id) {
                    mutableScreenState.value = mutableScreenState.value.copy(paperExecutionInProgress = false)
                }
            }
        }
    }


    fun processPendingPaperOrders() {
        val state = mutableScreenState.value
        val portfolio = state.selectedPortfolio ?: return
        val accountId = state.operationAccountId ?: return
        val token = runCatching { credentialStore.read() }.getOrNull()
        val policy = paperExecutionPolicyStore.read()
        if (token.isNullOrBlank() || policy == null) {
            publishScreenError(IllegalStateException("Configura token EODHD y política paper"), "No se pueden procesar órdenes pendientes")
            return
        }
        if (state.paperExecutionInProgress) return
        mutableScreenState.value = state.copy(
            paperExecutionInProgress = true,
            paperExecutionSummary = "Actualizando cotizaciones de órdenes pendientes…"
        )
        viewModelScope.launch {
            try {
                data class PendingOrderTarget(
                    val proposal: PaperOrderProposalEntity,
                    val listing: ListingEntity,
                    val target: PaperQuoteTarget
                )
                val openOrders = paperTradingRepository.ordersForPortfolio(portfolio.id).filter {
                    it.brokerAccountId == accountId && it.status in OPEN_PAPER_ORDER_STATUSES
                }
                require(openOrders.isNotEmpty()) { "No hay órdenes pendientes para esta cuenta" }
                val proposals = paperTradingRepository.proposalsForPortfolio(portfolio.id).associateBy { it.id }
                val mappingNow = System.currentTimeMillis()
                val targets = openOrders.map { order ->
                    val proposal = proposals[order.proposalId]
                        ?: throw IllegalStateException("La orden no tiene propuesta persistida")
                    require(PaperQuoteApprovalCodec.matchesPolicy(proposal.approvedQuotePayload, policy)) {
                        "La política de costes cambió desde la aprobación; restaura los supuestos originales o cancela la orden"
                    }
                    val listing = repository.listingsForInstrument(proposal.instrumentId)
                        .singleOrNull { it.id == proposal.listingId && it.status == ListingStatus.ACTIVE.name }
                        ?: throw IllegalStateException("La orden no tiene un listing activo verificable")
                    val mappings = repository.providerMappingsForListing(listing.id).filter { mapping ->
                        mapping.providerId == "EODHD" &&
                            mapping.status == ProviderMappingStatus.VERIFIED.name &&
                            mapping.verifiedAtEpochMillis != null &&
                            (mapping.validFromEpochMillis?.let { it <= mappingNow } ?: true) &&
                            (mapping.validToEpochMillis?.let { mappingNow < it } ?: true)
                    }
                    require(mappings.size == 1) { "Cada orden necesita un mapping EODHD verificado" }
                    val mapping = mappings.single()
                    PendingOrderTarget(
                        proposal,
                        listing,
                        PaperQuoteTarget(
                            listingId = listing.id,
                            instrumentId = listing.instrumentId,
                            mic = listing.mic,
                            tradingCurrency = listing.tradingCurrency,
                            providerSymbol = mapping.providerSymbol,
                            providerExchange = mapping.providerExchange.orEmpty(),
                            timezone = listing.timezone
                        )
                    )
                }
                require(targets.map { it.listing.tradingCurrency }.distinct().size == 1) {
                    "Una sesión paper solo puede procesar una divisa por cuenta"
                }
                require(targets.groupBy { it.listing.instrumentId }.values.all { group ->
                    group.map { it.listing.id }.distinct().size == 1
                }) { "Hay órdenes del mismo instrumento asociadas a listings distintos" }

                val calendar = EodhdPaperSessionCalendar(
                    apiToken = token,
                    sessionOverrideLookup = { mic, date ->
                        sessionOverrideRepository.findLatest(mic, date)
                    }
                )
                val quoteProvider = EodhdPaperQuoteProvider(
                    apiToken = token,
                    maxQuoteAgeMillis = policy.maxQuoteAgeMillis,
                    sessionWindowLookup = calendar::sessionWindow
                )
                targets.distinctBy { it.listing.id }.forEach { item ->
                    require(targets.filter { it.listing.id == item.listing.id }.all { pending ->
                        PaperQuoteApprovalCodec.matchesListingMapping(pending.proposal.approvedQuotePayload, pending.target)
                    }) { "El mapping del listing cambió desde la aprobación original; cancela la orden y crea una nueva propuesta" }
                    val quote = quoteProvider.fetch(item.target)
                        ?: throw IllegalStateException("EODHD no ha resuelto bid/ask para ${item.listing.localSymbol}")
                    require(quote.sessionOpen) { "La sesión de ${item.listing.localSymbol} está cerrada" }
                    paperQuoteSource.update(quote)
                }
                val runtime = PaperTradingRuntime(
                    portfolioRepository = repository,
                    paperTradingRepository = paperTradingRepository,
                    persistence = paperBrokerPersistence,
                    marketDataSource = paperQuoteSource,
                    policy = policy,
                    supportedMarkets = setOf("XNAS", "XNYS")
                )
                val currency = targets.first().listing.tradingCurrency
                val session = runtime.sessionFor(portfolio.id, accountId, currency)
                val updated = session.processPendingOrders()
                refreshPaperTrading(portfolio.id)
                val summary = "Órdenes pendientes actualizadas: ${updated.size} · divisa: $currency"
                mutableScreenState.value = mutableScreenState.value.copy(paperExecutionSummary = summary)
                publishMessage(summary)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                runCatching { refreshPaperTrading(portfolio.id) }
                mutableScreenState.value = mutableScreenState.value.copy(
                    paperExecutionSummary = "Procesamiento bloqueado: ${failure.message ?: failure.javaClass.simpleName}"
                )
                publishScreenError(failure, "No se pudieron procesar las órdenes pendientes")
            } finally {
                if (mutableScreenState.value.selectedPortfolio?.id == portfolio.id) {
                    mutableScreenState.value = mutableScreenState.value.copy(paperExecutionInProgress = false)
                }
            }
        }
    }

    fun cancelPaperOrder(orderId: String) {
        val state = mutableScreenState.value
        val portfolio = state.selectedPortfolio ?: return
        val accountId = state.operationAccountId ?: return
        if (state.paperExecutionInProgress) return
        val order = state.paperOrders.singleOrNull {
            it.id == orderId && it.brokerAccountId == accountId && it.status in OPEN_PAPER_ORDER_STATUSES
        } ?: return
        val policy = paperExecutionPolicyStore.read() ?: PaperExecutionPolicy(
            maxQuoteAgeMillis = 20L * 60L * 1_000L,
            slippageBps = BigDecimal.ZERO,
            fixedFee = BigDecimal.ZERO,
            proportionalFeeRate = BigDecimal.ZERO
        )
        mutableScreenState.value = state.copy(paperExecutionInProgress = true)
        viewModelScope.launch {
            try {
                val runtime = PaperTradingRuntime(
                    portfolioRepository = repository,
                    paperTradingRepository = paperTradingRepository,
                    persistence = paperBrokerPersistence,
                    marketDataSource = paperQuoteSource,
                    policy = policy,
                    supportedMarkets = setOf("XNAS", "XNYS")
                )
                val proposal = paperTradingRepository.proposalsForPortfolio(portfolio.id)
                    .singleOrNull { it.id == order.proposalId }
                    ?: throw IllegalStateException("La orden no tiene propuesta persistida")
                val request = PaperBrokerStateCodec.decodeRequestPayload(proposal.requestPayload)
                val session = runtime.sessionFor(portfolio.id, accountId, request.currency)
                when (session.cancelOrder(order.id)) {
                    is BrokerCancellationResult.Cancelled -> publishMessage("Orden paper cancelada")
                    is BrokerCancellationResult.Rejected -> publishMessage("El simulador no pudo cancelar la orden")
                    is BrokerCancellationResult.Unknown -> publishMessage("El simulador no reconoce la orden; revisa el estado persistido")
                }
                refreshPaperTrading(portfolio.id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                publishScreenError(failure, "No se pudo cancelar la orden paper")
            } finally {
                if (mutableScreenState.value.selectedPortfolio?.id == portfolio.id) {
                    mutableScreenState.value = mutableScreenState.value.copy(paperExecutionInProgress = false)
                }
            }
        }
    }


    fun rejectPaperProposal(proposalId: String) {
        val portfolio = mutableScreenState.value.selectedPortfolio ?: return
        viewModelScope.launch {
            try {
                paperTradingRepository.rejectProposal(
                    proposalId = proposalId,
                    approver = "local-user",
                    nowEpochMillis = System.currentTimeMillis(),
                    note = "Rechazada desde AportIQ"
                )
                refreshPaperTrading(portfolio.id)
                publishMessage("Propuesta rechazada.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                publishScreenError(failure, "No se pudo rechazar la propuesta")
            }
        }
    }

    private suspend fun refreshPaperTrading(portfolioId: String) {
        val proposals = paperTradingRepository.proposalsForPortfolio(portfolioId)
        val orders = paperTradingRepository.ordersForPortfolio(portfolioId)
        val executions = paperTradingRepository.executionsForPortfolio(portfolioId)
        if (mutableScreenState.value.selectedPortfolio?.id == portfolioId) {
            mutableScreenState.value = mutableScreenState.value.copy(
                paperProposals = proposals,
                paperOrders = orders,
                paperExecutions = executions
            )
        }
    }

    fun selectAccountFilter(accountId: String?) {
        if (mutableScreenState.value.paperExecutionInProgress) return
        mutableScreenState.value = mutableScreenState.value.selectingAccount(accountId)
        mutableScreenState.value.selectedPortfolio?.let { portfolio ->
            viewModelScope.launch {
                try {
                    refreshLedger(portfolio.id)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    publishScreenError(failure, "No se pudieron cargar los movimientos")
                }
            }
        }
    }

    fun selectOperationAccount(accountId: String?) {
        val state = mutableScreenState.value
        if (accountId != null && state.brokerAccounts.none { it.id == accountId }) return
        mutableScreenState.value = state.copy(operationAccountId = accountId)
    }

    fun selectTransferSource(accountId: String?) {
        val state = mutableScreenState.value
        if (accountId != null && state.brokerAccounts.none { it.id == accountId }) return
        val target = if (state.transferTargetAccountId == accountId) {
            state.brokerAccounts.firstOrNull { it.id != accountId }?.id
        } else state.transferTargetAccountId
        mutableScreenState.value = state.copy(transferSourceAccountId = accountId, transferTargetAccountId = target)
    }

    fun selectTransferTarget(accountId: String?) {
        val state = mutableScreenState.value
        if (accountId != null && (state.brokerAccounts.none { it.id == accountId } || accountId == state.transferSourceAccountId)) return
        mutableScreenState.value = state.copy(transferTargetAccountId = accountId)
    }

    fun selectInstrument(instrumentId: String?) {
        if (mutableScreenState.value.paperExecutionInProgress) return
        lastPaperQuoteTarget?.listingId?.let { previous ->
            mutableScreenState.value.listings.singleOrNull { it.id == previous }?.let { paperQuoteSource.clear(it.instrumentId) }
        }
        lastPaperQuoteTarget = null
        mutableScreenState.value = mutableScreenState.value.selectingInstrument(instrumentId)
        if (instrumentId == null) return
        viewModelScope.launch {
            try {
                val listings = repository.listingsForInstrument(instrumentId)
                val now = System.currentTimeMillis()
                val classification = repository.assetClassificationAsOf(instrumentId, now, now)
                if (mutableScreenState.value.selectedInstrumentId == instrumentId) {
                    mutableScreenState.value = mutableScreenState.value.copy(
                        listings = listings,
                        assetClassSelection = classification?.assetClass?.name ?: AssetClass.EQUITY.name,
                        assetClassificationSummary = classification?.let {
                            "${it.assetClass} · ${it.verificationMethod} · verificada en ${it.verifiedAtEpochMillis}"
                        } ?: "Sin clasificación verificada. No se usará `assetType` como sustituto."
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                publishScreenError(failure, "No se pudieron cargar los datos del instrumento")
            }
        }
    }

    fun selectAssetClass(assetClassName: String) {
        val assetClass = runCatching { AssetClass.valueOf(assetClassName) }.getOrNull() ?: return
        if (assetClass == AssetClass.CASH) return
        mutableScreenState.value = mutableScreenState.value.copy(assetClassSelection = assetClass.name)
    }

    fun confirmSelectedInstrumentClassification() {
        val state = mutableScreenState.value
        val instrumentId = state.selectedInstrumentId ?: return
        val assetClass = runCatching { AssetClass.valueOf(state.assetClassSelection) }.getOrNull() ?: return
        if (assetClass == AssetClass.CASH) return
        viewModelScope.launch {
            try {
                val now = System.currentTimeMillis()
                val classification = VerifiedAssetClassification(
                    instrumentId = instrumentId,
                    assetClass = assetClass,
                    taxonomyVersion = ASSET_CLASS_TAXONOMY_VERSION,
                    sourceId = "USER_CONFIRMATION",
                    verifiedAtEpochMillis = now,
                    verificationMethod = ClassificationVerificationMethod.USER_CONFIRMED,
                    validFromEpochMillis = now
                )
                repository.saveAssetClassification(classification)
                if (mutableScreenState.value.selectedInstrumentId == instrumentId) {
                    mutableScreenState.value = mutableScreenState.value.copy(
                        assetClassificationSummary = "${assetClass.name} · confirmada por el usuario · ${now}"
                    )
                }
                publishMessage("Clasificación ${assetClass.name} confirmada para el instrumento")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                publishScreenError(failure, "No se pudo guardar la clasificación del instrumento")
            }
        }
    }

    fun selectListing(listingId: String?) {
        val state = mutableScreenState.value
        if (state.paperExecutionInProgress) return
        if (listingId != null && state.listings.none { it.id == listingId && it.status == ListingStatus.ACTIVE.name }) return
        lastPaperQuoteTarget?.listingId?.let { previous ->
            state.listings.singleOrNull { it.id == previous }?.let { paperQuoteSource.clear(it.instrumentId) }
        }
        lastPaperQuoteTarget = null
        mutableScreenState.value = state.copy(
            selectedListingId = listingId,
            paperQuoteSummary = if (listingId == null) "Selecciona un listing para consultar su bid/ask." else "Cotización paper todavía no consultada.",
            paperQuoteInProgress = false,
            paperQuoteListingId = null
        )
    }

    /**
     * Fetches a delayed bid/ask snapshot for the selected listing. This is
     * informational only: it does not submit or approve any paper order.
     */
    fun refreshPaperQuote() {
        val state = mutableScreenState.value
        if (state.paperExecutionInProgress) return
        val listing = state.listings.singleOrNull { it.id == state.selectedListingId }
        if (listing == null) {
            publishScreenError(IllegalStateException("Selecciona un listing activo"), "Selecciona un listing activo")
            return
        }
        val token = runCatching { credentialStore.read() }.getOrNull()
        if (token.isNullOrBlank()) {
            publishScreenError(IllegalStateException("Configura el token EODHD"), "Configura el token EODHD")
            return
        }
        lastPaperQuoteTarget = null
        paperQuoteSource.clear(listing.instrumentId)
        mutableScreenState.value = state.copy(
            paperQuoteInProgress = true,
            paperQuoteListingId = null,
            paperQuoteSummary = "Consultando bid/ask retrasado de EODHD…"
        )
        viewModelScope.launch {
            try {
                val now = System.currentTimeMillis()
                val mappings = repository.providerMappingsForListing(listing.id).filter { mapping ->
                    mapping.providerId == "EODHD" &&
                        mapping.status == ProviderMappingStatus.VERIFIED.name &&
                        mapping.verifiedAtEpochMillis != null &&
                        (mapping.validFromEpochMillis?.let { it <= now } ?: true) &&
                        (mapping.validToEpochMillis?.let { now < it } ?: true)
                }
                require(mappings.size == 1) {
                    "El listing necesita exactamente un mapping EODHD verificado y vigente"
                }
                val mapping = mappings.single()
                val target = PaperQuoteTarget(
                    listingId = listing.id,
                    instrumentId = listing.instrumentId,
                    mic = listing.mic,
                    tradingCurrency = listing.tradingCurrency,
                    providerSymbol = mapping.providerSymbol,
                    providerExchange = mapping.providerExchange.orEmpty(),
                    timezone = listing.timezone
                )
                val calendar = EodhdPaperSessionCalendar(
                    apiToken = token,
                    sessionOverrideLookup = { mic, date ->
                        sessionOverrideRepository.findLatest(mic, date)
                    }
                )
                val policy = paperExecutionPolicyStore.read()
                val quote = EodhdPaperQuoteProvider(
                    apiToken = token,
                    maxQuoteAgeMillis = policy?.maxQuoteAgeMillis ?: 20L * 60L * 1_000L,
                    sessionWindowLookup = calendar::sessionWindow
                ).fetch(target)
                if (mutableScreenState.value.selectedListingId == listing.id) {
                    if (quote != null) {
                        paperQuoteSource.update(quote)
                        lastPaperQuoteTarget = target.takeIf { quote.sessionOpen }
                    } else {
                        paperQuoteSource.clear(listing.instrumentId)
                        lastPaperQuoteTarget = null
                    }
                    val summary = quote?.let {
                        "EODHD delayed · bid ${it.bidPrice} (${it.bidAvailableQuantity}) · ask ${it.askPrice} (${it.askAvailableQuantity}) · ${it.currency} · bid ${Instant.ofEpochMilli(it.bidObservedAtEpochMillis)} · ask ${Instant.ofEpochMilli(it.askObservedAtEpochMillis)} · ${if (it.sessionOpen) "sesión abierta" else "sesión cerrada"}"
                    } ?: "EODHD no ha resuelto una cotización bid/ask para este listing."
                    mutableScreenState.value = mutableScreenState.value.copy(
                        paperQuoteSummary = summary,
                        paperQuoteListingId = quote?.takeIf { it.sessionOpen }?.let { listing.id }
                    )
                }
                publishMessage(if (quote == null) "No hay bid/ask verificable para el listing seleccionado" else "Cotización paper retrasada actualizada")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                paperQuoteSource.clear(listing.instrumentId)
                lastPaperQuoteTarget = null
                if (mutableScreenState.value.selectedListingId == listing.id) {
                    mutableScreenState.value = mutableScreenState.value.copy(
                        paperQuoteSummary = "Cotización no disponible: ${failure.message ?: failure.javaClass.simpleName}",
                        paperQuoteListingId = null
                    )
                }
                publishScreenError(failure, "No se pudo consultar la cotización paper")
            } finally {
                if (mutableScreenState.value.selectedListingId == listing.id) {
                    mutableScreenState.value = mutableScreenState.value.copy(paperQuoteInProgress = false)
                }
            }
        }
    }

    fun saveEodhdToken(token: String) {
        try {
            credentialStore.save(token)
            mutableScreenState.value = mutableScreenState.value.copy(
                eodhdTokenConfigured = true,
                marketDataStatus = "Credencial EODHD guardada de forma cifrada."
            )
            publishMessage("Credencial EODHD guardada")
        } catch (failure: Exception) {
            publishScreenError(failure, "No se pudo guardar la credencial EODHD")
        }
    }

    fun registerEodhdMapping(listingId: String, providerSymbol: String, providerExchange: String) {
        val listing = mutableScreenState.value.listings.singleOrNull { it.id == listingId } ?: run {
            publishScreenError(IllegalArgumentException("Selecciona un listing activo"), "Selecciona un listing activo")
            return
        }
        val symbol = providerSymbol.trim()
        val exchange = providerExchange.trim().uppercase()
        if (symbol.isBlank() || exchange.isBlank()) {
            publishScreenError(IllegalArgumentException("El símbolo y exchange EODHD son obligatorios"), "Completa el mapping EODHD")
            return
        }
        viewModelScope.launch {
            try {
                val existing = repository.providerMappingsForListing(listingId)
                    .filter { it.providerId == "EODHD" }
                require(existing.isEmpty()) {
                    "Este listing ya tiene un mapping EODHD. No se crea un segundo mapping ambiguo."
                }
                val now = System.currentTimeMillis()
                repository.registerProviderMapping(
                    ProviderInstrumentMapping(
                        id = UUID.randomUUID().toString(),
                        providerId = "EODHD",
                        listingId = listingId,
                        providerSymbol = symbol,
                        providerExchange = exchange,
                        verifiedAtEpochMillis = now,
                        verificationMethod = "USER_CONFIRMED_EODHD_SYMBOL_AND_EXCHANGE",
                        status = ProviderMappingStatus.VERIFIED
                    )
                )
                mutableScreenState.value = mutableScreenState.value.copy(
                    marketDataStatus = "Mapping EODHD verificado manualmente para ${listing.localSymbol}."
                )
                publishMessage("Mapping EODHD registrado")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                publishScreenError(failure, "No se pudo registrar el mapping EODHD")
            }
        }
    }


    fun recordMarketSessionOverride(
        exchangeCode: String,
        sessionDate: String,
        type: MarketSessionOverrideType,
        finalCloseTimeLocal: String?,
        announcedAtUtc: String,
        operatorBulletinUrl: String,
        governmentDecreeUrl: String?
    ) {
        viewModelScope.launch {
            try {
                val now = System.currentTimeMillis()
                val override = com.aportiq.core.domain.MarketSessionOverride(
                    id = UUID.randomUUID().toString(),
                    exchangeCode = exchangeCode.trim().uppercase(),
                    sessionDate = LocalDate.parse(sessionDate.trim()),
                    type = type,
                    finalCloseTimeLocal = finalCloseTimeLocal?.trim()?.takeIf { it.isNotBlank() }?.let(LocalTime::parse),
                    operatorBulletinUrl = operatorBulletinUrl.trim(),
                    governmentDecreeUrl = governmentDecreeUrl?.trim()?.takeIf { it.isNotBlank() },
                    announcedAtEpochMillis = Instant.parse(announcedAtUtc.trim()).toEpochMilli(),
                    recordedAtEpochMillis = now
                )
                sessionOverrideRepository.record(override)
                mutableScreenState.value = mutableScreenState.value.copy(
                    marketDataStatus = "Excepción oficial registrada para ${override.exchangeCode} · ${override.sessionDate}."
                )
                publishMessage("Excepción de calendario guardada")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                publishScreenError(failure, "No se pudo registrar la excepción de calendario")
            }
        }
    }

    fun syncEodhdPrices() {
        if (mutableScreenState.value.eodhdSyncInProgress) return
        val token = runCatching { credentialStore.read() }.getOrNull()
        if (token.isNullOrBlank()) {
            marketPriceSyncStatusStore.recordAttempt(
                System.currentTimeMillis(),
                EodhdMarketPriceSyncOutcome.NOT_CONFIGURED
            )
            mutableScreenState.value = mutableScreenState.value.copy(
                marketDataStatus = marketPriceSyncStatusStore.read().toDisplayText()
            )
            return
        }
        mutableScreenState.value = mutableScreenState.value.copy(
            eodhdSyncInProgress = true,
            marketDataStatus = "Sincronizando cierres diarios EODHD…"
        )
        viewModelScope.launch {
            try {
                val provider = EodhdMarketPriceProvider(
                    apiToken = token,
                    sessionOverrideLookup = { exchange, date ->
                        sessionOverrideRepository.findLatest(exchange, date)
                    }
                )
                val now = System.currentTimeMillis()
                val result = EodhdMarketPriceSyncUseCase(
                    portfolioRepository = repository,
                    marketPriceRepository = marketPriceRepository,
                    provider = provider,
                    nowEpochMillis = System::currentTimeMillis
                ).sync(
                    fromEpochMillis = (now - 30L * 24L * 60L * 60L * 1_000L).coerceAtLeast(0L),
                    toEpochMillis = now
                )
                marketPriceSyncStatusStore.recordSuccess(
                    now,
                    result.observationCount,
                    providerReturnedEmpty = result.status == com.aportiq.core.data.MarketPriceSyncStatus.EMPTY
                )
                mutableScreenState.value = mutableScreenState.value.copy(
                    marketDataStatus = marketPriceSyncStatusStore.read().toDisplayText()
                )
                mutableScreenState.value.selectedPortfolio?.id?.let { refreshLedger(it) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val retryable = when (failure) {
                    is com.aportiq.core.data.MarketPriceProviderException -> failure.retryable
                    is java.io.IOException -> true
                    else -> false
                }
                marketPriceSyncStatusStore.recordAttempt(
                    System.currentTimeMillis(),
                    if (retryable) EodhdMarketPriceSyncOutcome.RETRYABLE_FAILURE
                    else EodhdMarketPriceSyncOutcome.PERMANENT_FAILURE,
                    failure.javaClass.simpleName
                )
                mutableScreenState.value = mutableScreenState.value.copy(
                    marketDataStatus = marketPriceSyncStatusStore.read().toDisplayText()
                )
            } finally {
                mutableScreenState.value = mutableScreenState.value.copy(eodhdSyncInProgress = false)
            }
        }
    }

    fun createPortfolio(name: String, currency: String) {
        viewModelScope.launch {
            try {
                repository.createPortfolio(name, currency)
                publishMessage("Cartera creada")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                publishScreenError(failure, "No se pudo crear la cartera")
            }
        }
    }

    fun createBrokerAccount(displayName: String) {
        val portfolio = mutableScreenState.value.selectedPortfolio ?: run {
            publishScreenError(IllegalStateException("Selecciona una cartera"), "Selecciona una cartera")
            return
        }
        viewModelScope.launch {
            try {
                val account = repository.createManualBrokerAccount(portfolio.id, displayName)
                val accounts = repository.brokerAccounts(portfolio.id)
                if (mutableScreenState.value.selectedPortfolio?.id == portfolio.id) {
                    mutableScreenState.value = mutableScreenState.value.copy(
                        brokerAccounts = accounts,
                        operationAccountId = account.id,
                        transferSourceAccountId = account.id,
                        transferTargetAccountId = accounts.firstOrNull { it.id != account.id }?.id
                    )
                }
                publishMessage("Cuenta ${account.displayName} creada")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                publishScreenError(failure, "No se pudo crear la cuenta")
            }
        }
    }

    fun registerListing(request: RegisterListingRequest) {
        val state = mutableScreenState.value
        val portfolio = state.selectedPortfolio ?: return
        val selectedInstrumentId = state.selectedInstrumentId
        val selectedInstrument = state.instruments.firstOrNull { it.id == selectedInstrumentId }
        viewModelScope.launch {
            try {
                val instrument = if (selectedInstrument == null) {
                    InstrumentReference(
                        id = UUID.randomUUID().toString(),
                        name = request.instrumentName.trim(),
                        instrumentType = request.instrumentType.trim()
                    )
                } else {
                    InstrumentReference(
                        id = selectedInstrument.id,
                        name = selectedInstrument.name,
                        instrumentType = selectedInstrument.assetType
                    )
                }
                val listing = Listing(
                    id = UUID.randomUUID().toString(),
                    instrumentId = instrument.id,
                    mic = request.mic.trim().uppercase(),
                    localSymbol = request.localSymbol.trim().uppercase(),
                    tradingCurrency = request.tradingCurrency.trim().uppercase(),
                    timezone = request.timezone.trim(),
                    calendarId = request.calendarId.trim().uppercase(),
                    status = ListingStatus.ACTIVE
                )
                if (selectedInstrument == null) repository.createInstrumentWithListing(instrument, listing)
                else repository.registerListing(listing)
                val instruments = repository.instruments()
                val listings = repository.listingsForInstrument(instrument.id)
                val current = mutableScreenState.value
                if (current.selectedPortfolio?.id == portfolio.id && current.selectedInstrumentId == selectedInstrumentId) {
                    mutableScreenState.value = current.copy(
                        instruments = instruments,
                        selectedInstrumentId = instrument.id,
                        listings = listings,
                        selectedListingId = listing.id
                    )
                }
                publishMessage("Listing ${listing.localSymbol} registrado")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                publishScreenError(failure, "No se pudo registrar el listing")
            }
        }
    }

    fun recordOperation(request: RecordPortfolioOperationRequest) {
        viewModelScope.launch {
            try {
                operationUseCase.execute(request)
                mutableCommandState.value = mutableCommandState.value.copy(
                    message = if (request.eventType == "TRANSFER") "Transferencia registrada" else "Operación registrada",
                    ledgerRevision = mutableCommandState.value.ledgerRevision + 1
                )
                if (mutableScreenState.value.selectedPortfolio?.id == request.portfolio.id) {
                    try {
                        refreshLedger(request.portfolio.id)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (refreshFailure: Exception) {
                        publishScreenError(refreshFailure, "Operación registrada, pero no se pudo actualizar el resumen")
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutableCommandState.value = mutableCommandState.value.copy(
                    message = failure.message ?: "No se pudo registrar la operación"
                )
            }
        }
    }

    fun correctTransfer(portfolioId: String, transferId: String) {
        viewModelScope.launch {
            try {
                repository.correctTransfer(portfolioId, transferId)
                mutableCommandState.value = mutableCommandState.value.copy(
                    message = "Corrección de transferencia registrada",
                    ledgerRevision = mutableCommandState.value.ledgerRevision + 1
                )
                if (mutableScreenState.value.selectedPortfolio?.id == portfolioId) {
                    try {
                        refreshLedger(portfolioId)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (refreshFailure: Exception) {
                        publishScreenError(refreshFailure, "Corrección registrada, pero no se pudo actualizar el resumen")
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutableCommandState.value = mutableCommandState.value.copy(
                    message = failure.message ?: "No se pudo corregir la transferencia"
                )
            }
        }
    }

    fun clearMessage() {
        mutableCommandState.value = mutableCommandState.value.copy(message = null)
        mutableScreenState.value = mutableScreenState.value.copy(message = null)
    }

    private suspend fun refreshLedger(portfolioId: String) {
        val refreshToken = ++ledgerRefreshToken
        val allRows = repository.ledgerEvents(portfolioId)
        val state = mutableScreenState.value
        if (state.selectedPortfolio?.id != portfolioId) return
        val events = allRows.map { row ->
            LedgerEvent(
                type = LedgerType.valueOf(row.type), currency = row.currency,
                cashAmount = BigDecimal(row.cashAmount), instrumentId = row.instrumentId,
                quantity = BigDecimal(row.quantity), unitPrice = BigDecimal(row.unitPrice),
                fee = BigDecimal(row.fee), occurredAtEpochMillis = row.occurredAtEpochMillis,
                id = row.id, reversesEventId = row.reversesEventId,
                brokerAccountId = row.brokerAccountId,
                accountAttribution = AccountAttribution.valueOf(row.accountAttribution),
                transferId = row.transferId, reversesTransferId = row.reversesTransferId,
                listingId = row.listingId
            )
        }
        val projection = LedgerProjector.projectDetailed(events)

        val snapshot = projection.consolidated
        val valuationAt = System.currentTimeMillis()
        val marketObservations = marketPriceRepository.observationsAsOf(
            source = "EODHD",
            asOfEpochMillis = valuationAt,
            maxAgeMillis = 7L * 24L * 60L * 60L * 1_000L
        )
        val marketValuation = PortfolioMarketValuationCalculator.calculate(
            snapshot = snapshot,
            observations = marketObservations,
            asOfEpochMillis = valuationAt,
            maxAgeMillis = 7L * 24L * 60L * 60L * 1_000L
        )
        val valuationLines = marketValuation.byCurrency.values.joinToString("\\n") { value ->
            "${value.currency}: efectivo ${value.cash.toPlainString()} + posiciones ${value.positionsMarketValue.toPlainString()} = ${value.totalEquity.toPlainString()}"
        }
        val missingPrices = marketValuation.missingPriceListingIds
            .joinToString(", ")
            .takeIf { it.isNotBlank() }
        val marketValuationSummary = buildString {
            append("Valoración por divisa (RAW EODHD, máximo 7 días; sin conversión FX):")
            append("\\n")
            append(valuationLines.ifBlank { "Sin efectivo ni precios de mercado disponibles." })
            if (missingPrices != null) {
                append("\\nSin precio reciente o listing: ")
                append(missingPrices)
            }
        }
        val riskReportSummary = buildRiskReportSummary(portfolioId, valuationAt)
        val cash = snapshot.cashByCurrency.entries.joinToString { "${it.key}: ${it.value.toPlainString()}" }.ifBlank { "0" }
        val positions = snapshot.positions.values.joinToString { position ->
            "${position.instrumentId} · ${position.listingId ?: "histórico sin listing"} · ${position.currency}: ${position.quantity.toPlainString()} uds. · coste medio ${position.averageCost.toPlainString()}"
        }.ifBlank { "Sin posiciones" }
        val accountCash = projection.accounts.entries.joinToString("; ") { (id, accountSnapshot) ->
            val label = state.brokerAccounts.firstOrNull { it.id == id }?.displayName ?: id
            "$label: " + accountSnapshot.cashByCurrency.entries.joinToString { "${it.key} ${it.value.toPlainString()}" }
        }.ifBlank { "Sin efectivo atribuido a cuentas" }
        val portfolioCash = projection.cashByCurrencyAtPortfolioLevel.entries.joinToString { "${it.key} ${it.value.toPlainString()}" }.ifBlank { "0" }
        val legacyCash = projection.cashByCurrencyLegacyUnattributed.entries.joinToString { "${it.key} ${it.value.toPlainString()}" }.ifBlank { "0" }
        val ledgerSummary = "Efectivo consolidado — $cash\nPor cuenta — $accountCash\nNivel cartera — $portfolioCash\nHistórico sin atribución — $legacyCash\nPosiciones — $positions"
        val correctedTransferIds = allRows.mapNotNull { it.reversesTransferId }.toSet()
        val correctable = allRows.asSequence()
            .filter { (it.type == "TRANSFER_OUT" || it.type == "TRANSFER_IN") && it.reversesTransferId == null }
            .groupBy { it.transferId }
            .values
            .filter { legs -> legs.size == 2 && legs.any { it.type == "TRANSFER_IN" } }
            .mapNotNull { legs ->
                val transferId = legs.first().transferId ?: return@mapNotNull null
                if (transferId in correctedTransferIds) null
                else Pair(legs.single { it.type == "TRANSFER_OUT" }, legs.single { it.type == "TRANSFER_IN" })
            }
            .sortedByDescending { maxOf(it.first.occurredAtEpochMillis, it.second.occurredAtEpochMillis) }
            .toList()
        val filteredRows = state.selectedAccountId?.let { repository.ledgerEventsForAccount(portfolioId, it) } ?: allRows
        val accountSummary = filteredRows.takeLast(12).asReversed().joinToString("\n") { row ->
            val accountLabel = row.brokerAccountId?.let { id ->
                state.brokerAccounts.firstOrNull { it.id == id }?.displayName ?: id
            } ?: if (row.accountAttribution == "PORTFOLIO") "Cartera" else "Histórico"
            val transferLabel = row.transferId?.let { " · transferencia ${it.take(8)}" } ?: ""
            val correctionLabel = row.reversesTransferId?.let { " · corrige ${it.take(8)}" } ?: ""
            val correctionStatus = if (row.transferId != null && allRows.any { it.reversesTransferId == row.transferId }) " · corregida" else ""
            "${row.type} · $accountLabel · ${row.currency} ${row.cashAmount}$transferLabel$correctionLabel$correctionStatus · ${row.occurredAtEpochMillis}"
        }.ifBlank { "No hay movimientos para este filtro." }
        val current = mutableScreenState.value
        if (refreshToken == ledgerRefreshToken &&
            current.selectedPortfolio?.id == portfolioId &&
            current.selectedAccountId == state.selectedAccountId
        ) {
            mutableScreenState.value = current.copy(
                ledgerSummary = ledgerSummary,
                accountLedgerSummary = accountSummary,
                marketValuationSummary = marketValuationSummary,
                riskReportSummary = riskReportSummary,
                correctableTransfers = correctable
            )
        }
    }


    fun generatePeriodicReport() {
        val portfolio = mutableScreenState.value.selectedPortfolio ?: return
        viewModelScope.launch {
            try {
                val history = snapshotDao.getHistory(portfolio.id).sortedBy { it.valuationAtEpochMillis }
                val report = buildPeriodicReportInput(portfolio, history)
                val calculated = PortfolioPeriodicReportCalculator.calculate(report)
                val csv = PortfolioPeriodicReportCsvExporter.export(
                    PortfolioPeriodicReportCollectionCalculator.calculate(listOf(report))
                )
                mutableScreenState.value = mutableScreenState.value.copy(
                    periodicReportSummary = formatPeriodicReportSummary(calculated),
                    periodicReportCsv = csv
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutableScreenState.value = mutableScreenState.value.copy(
                    periodicReportSummary = "Informe no disponible: ${failure.message ?: "datos incompletos"}",
                    periodicReportCsv = null
                )
            }
        }
    }

    fun generateGlobalPeriodicReport() {
        val portfolios = mutableScreenState.value.portfolios
        if (portfolios.isEmpty()) return
        viewModelScope.launch {
            try {
                val histories = portfolios.associate { portfolio ->
                    portfolio.id to snapshotDao.getHistory(portfolio.id).sortedBy { it.valuationAtEpochMillis }
                }
                require(histories.values.all { it.size >= 2 }) {
                    "Todas las carteras necesitan al menos dos snapshots completos para el informe global"
                }
                val commonDates = histories.values
                    .map { rows -> rows.map { it.valuationDateUtc }.toSet() }
                    .reduce { common, next -> common intersect next }
                    .sorted()
                require(commonDates.size >= 2) {
                    "Las carteras no comparten al menos dos fechas de valoración UTC"
                }
                val inputs = portfolios.map { portfolio ->
                    val rows = histories.getValue(portfolio.id)
                        .filter { it.valuationDateUtc in commonDates }
                    buildPeriodicReportInput(portfolio, rows)
                }
                val collection = PortfolioPeriodicReportCollectionCalculator.calculate(inputs)
                val csv = PortfolioPeriodicReportCsvExporter.export(collection)
                val summaries = collection.reports.joinToString("\\n\\n") { formatPeriodicReportSummary(it) }
                mutableScreenState.value = mutableScreenState.value.copy(
                    periodicReportSummary = "Informe global · ${collection.reports.size} carteras · periodo común UTC\n\n${summaries}",
                    periodicReportCsv = csv
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutableScreenState.value = mutableScreenState.value.copy(
                    periodicReportSummary = "Informe global no disponible: ${failure.message ?: "datos incompletos"}",
                    periodicReportCsv = null
                )
            }
        }
    }

    fun sharePeriodicReportCsv() {
        val csv = mutableScreenState.value.periodicReportCsv ?: return
        val context = getApplication<Application>()
        val exportDirectory = File(context.cacheDir, "reports").apply { mkdirs() }
        val exportFile = File(exportDirectory, "aportiq-report-${System.currentTimeMillis()}.csv")
        exportFile.writeText(csv, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(
            context,
            context.packageName + ".fileprovider",
            exportFile
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_SUBJECT, "Informe periódico AportIQ")
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(context.contentResolver, "Informe AportIQ", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(intent, "Compartir informe AportIQ")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private suspend fun buildPeriodicReportInput(
        portfolio: PortfolioEntity,
        history: List<com.aportiq.core.data.PortfolioValuationSnapshotEntity>,
        periodStart: Long = history.first().valuationAtEpochMillis,
        periodEnd: Long = history.last().valuationAtEpochMillis
    ): PortfolioPeriodicReportInput {
        require(history.size >= 2) { "Se necesitan al menos dos snapshots completos" }
        require(history.first().valuationAtEpochMillis == periodStart &&
            history.last().valuationAtEpochMillis == periodEnd
        ) { "Los snapshots no cubren los límites exactos del periodo común" }
        val ledgerRows = repository.ledgerEvents(portfolio.id)
        history.forEach { persisted ->
            val expectedDigest = PortfolioValuationSnapshotProvenance.digest(
                portfolio.id,
                persisted.valuationAtEpochMillis,
                ledgerRows,
                persisted.performancePayload
            )
            require(expectedDigest == persisted.provenanceDigest) {
                "El ledger point-in-time no coincide con el snapshot ${persisted.valuationDateUtc}"
            }
        }
        val complete = history.map { it.toCompleteDomain() }
        val valuations = complete.mapIndexed { index, snapshot ->
            val previousFlows = complete.getOrNull(index - 1)?.metadata?.externalFlowsBase ?: snapshot.metadata.externalFlowsBase
            PortfolioValuation(
                valuationAtEpochMillis = snapshot.metadata.valuationAtEpochMillis,
                totalEquity = snapshot.metadata.totalEquityBase,
                externalFlowSincePrevious = if (index == 0) BigDecimal.ZERO
                    else snapshot.metadata.externalFlowsBase.subtract(previousFlows)
            )
        }
        val risk = if (complete.size >= 3) {
            runCatching { calculateRiskReport(portfolio.id, System.currentTimeMillis(), history) }.getOrNull()
        } else null
        val events = ledgerRows.map { row ->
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
        return PortfolioPeriodicReportInput(
            portfolioId = portfolio.id,
            portfolioName = portfolio.name,
            baseCurrency = portfolio.baseCurrency,
            periodStartEpochMillis = periodStart,
            periodEndEpochMillis = periodEnd,
            valuations = valuations,
            ledgerEvents = events,
            benchmarkComparison = null,
            riskReport = risk
        )
    }

    private suspend fun calculateRiskReport(
        portfolioId: String,
        knowledgeAt: Long,
        history: List<com.aportiq.core.data.PortfolioValuationSnapshotEntity>
    ): PortfolioRiskReport {
        require(history.size >= 3) { "Se necesitan al menos tres snapshots para calcular riesgo" }
        val complete = history.map { it.toCompleteDomain() }
        val latest = complete.last()
        val classifications = latest.performance.positionExposuresBase
            .map { it.instrumentId }
            .distinct()
            .associateWith { instrumentId ->
                repository.assetClassificationAsOf(
                    instrumentId = instrumentId,
                    effectiveAtEpochMillis = latest.performance.valuationAtEpochMillis,
                    knowledgeAtEpochMillis = knowledgeAt
                ) ?: throw IllegalArgumentException("Falta clasificación verificada para $instrumentId")
            }
        return PortfolioRiskReportBuilder.calculate(
            snapshots = complete.map { it.performance },
            classifications = classifications,
            knowledgeAtEpochMillis = knowledgeAt,
            periodsPerYear = 365,
            maxDataAgeMillis = latest.metadata.maxDataAgeMillis,
            maxSnapshotAgeMillis = 36L * 60L * 60L * 1000L
        )
    }

    private fun formatPeriodicReportSummary(
        report: com.aportiq.core.domain.PortfolioPeriodicReport
    ): String {
        fun percent(value: BigDecimal) = value.multiply(BigDecimal("100"))
            .setScale(2, java.math.RoundingMode.HALF_UP).toPlainString() + "%"
        val flows = report.netExternalFlowsByCurrency.entries.joinToString("; ") {
            "${it.key} ${it.value.toPlainString()}"
        }.ifBlank { "sin flujos externos" }
        val fees = report.feesByCurrency.entries.joinToString("; ") {
            "${it.key} ${it.value.toPlainString()}"
        }.ifBlank { "sin comisiones registradas" }
        val operations = report.operationCounts.entries.joinToString("; ") { "${it.key}: ${it.value}" }
            .ifBlank { "sin operaciones" }
        val operationDetails = report.operations.takeLast(10).joinToString("\n") { operation ->
            val instrument = operation.instrumentId?.let { " · $it" } ?: ""
            val fee = if (operation.fee.signum() > 0) " · comisión ${operation.fee.toPlainString()} ${operation.currency}" else ""
            "${Instant.ofEpochMilli(operation.occurredAtEpochMillis)} · ${operation.type} · ${operation.currency} ${operation.cashAmount.toPlainString()}$instrument$fee"
        }.ifBlank { "Sin operaciones en el periodo" }
        return buildString {
            append("${report.portfolioName} · ${report.baseCurrency}\n")
            append("Periodo UTC: ${Instant.ofEpochMilli(report.periodStartEpochMillis)} – ${Instant.ofEpochMilli(report.periodEndEpochMillis)}\n")
            append("Patrimonio inicial/final: ${report.openingEquity.toPlainString()} / ${report.closingEquity.toPlainString()} ${report.baseCurrency}\n")
            append("Rentabilidad TWR: ${percent(report.twr)}\n")
            append("Flujos netos por divisa original: $flows\n")
            append("Comisiones por divisa original: $fees\n")
            append("Operaciones: $operations\n")
            append("Detalle reciente (máximo 10):\n$operationDetails\n")
            append(report.riskReport?.let {
                "Volatilidad anualizada: ${percent(it.metrics.annualizedVolatility)} · Drawdown máximo: ${percent(it.metrics.maximumDrawdown)}"
            } ?: "Riesgo: no disponible (histórico o cobertura insuficientes)")
            append("\nBenchmark: no disponible hasta enlazar series de índice verificadas para el periodo")
        }
    }

    private suspend fun buildRiskReportSummary(portfolioId: String, knowledgeAt: Long): String {
        val history = snapshotDao.getHistory(portfolioId)
        if (history.size < 3) {
            return "Histórico insuficiente: se necesitan al menos 3 snapshots diarios completos; disponibles: " +
                history.size + ". La captura diaria es best-effort y no reconstruye fechas pasadas con datos recibidos después."
        }
        return try {
            val ledgerRows = repository.ledgerEvents(portfolioId)
            history.forEach { persisted ->
                val expectedDigest = PortfolioValuationSnapshotProvenance.digest(
                    portfolioId,
                    persisted.valuationAtEpochMillis,
                    ledgerRows,
                    persisted.performancePayload
                )
                require(expectedDigest == persisted.provenanceDigest) {
                    "El ledger point-in-time cambió desde la captura del snapshot " + persisted.valuationDateUtc
                }
            }
            val complete = history.map { it.toCompleteDomain() }
            val latest = complete.last()
            val classifications = latest.performance.positionExposuresBase
                .map { it.instrumentId }
                .distinct()
                .associateWith { instrumentId ->
                    repository.assetClassificationAsOf(
                        instrumentId = instrumentId,
                        effectiveAtEpochMillis = latest.performance.valuationAtEpochMillis,
                        knowledgeAtEpochMillis = knowledgeAt
                    ) ?: throw IllegalArgumentException("Falta clasificación verificada para " + instrumentId)
                }
            val report = PortfolioRiskReportBuilder.calculate(
                snapshots = complete.map { it.performance },
                classifications = classifications,
                knowledgeAtEpochMillis = knowledgeAt,
                periodsPerYear = 365,
                maxDataAgeMillis = latest.metadata.maxDataAgeMillis,
                maxSnapshotAgeMillis = 36L * 60L * 60L * 1000L
            )
            val metrics = report.metrics
            val recoveryDuration = metrics.maximumDrawdownRecoveryDurationMillis
            val concentration = report.concentration
            fun percent(value: BigDecimal) = value.multiply(BigDecimal("100"))
                .setScale(2, java.math.RoundingMode.HALF_UP).toPlainString() + "%"
            fun shares(rows: List<com.aportiq.core.domain.ExposureShare>) =
                rows.joinToString("; ") { it.id + ": " + percent(it.weight) }
            buildString {
                append("Periodo UTC: " + complete.first().metadata.valuationDateUtc + " – " +
                    latest.metadata.valuationDateUtc + ". ")
                append("Muestras: " + metrics.returnSampleCount + " retornos (" +
                    metrics.periodsPerYear + " periodos/año).\n")
                append("Volatilidad anualizada: " + percent(metrics.annualizedVolatility) + ". ")
                append("Drawdown máximo: " + percent(metrics.maximumDrawdown) + ".")
                if (metrics.maximumDrawdownRecoveryAtEpochMillis == null && metrics.maximumDrawdown.signum() > 0) {
                    append(" Recuperación pendiente.")
                } else if (recoveryDuration != null) {
                    append(" Recuperación: " + recoveryDuration / 86_400_000L + " días.")
                }
                append("\nConcentración por activo: " + shares(concentration.byAsset) + ".")
                append("\nPor clase: " + shares(concentration.byAssetClass) + ".")
                append("\nPor divisa cotizada: " + shares(concentration.byQuoteCurrency) + ".")
                append("\nHHI activo/clase/divisa: " +
                    concentration.assetHhi.setScale(4, java.math.RoundingMode.HALF_UP) + " / " +
                    concentration.assetClassHhi.setScale(4, java.math.RoundingMode.HALF_UP) + " / " +
                    concentration.quoteCurrencyHhi.setScale(4, java.math.RoundingMode.HALF_UP))
            }
        } catch (failure: Exception) {
            "Informe no disponible: histórico incompleto, irregular o no verificable. " +
                (failure.message ?: "Revisa precios, FX y clasificaciones.")
        }
    }

    private fun publishMessage(message: String) {
        mutableScreenState.value = mutableScreenState.value.copy(message = message)
    }

    private fun publishScreenError(failure: Throwable, fallback: String) {
        mutableScreenState.value = mutableScreenState.value.copy(message = failure.message ?: fallback)
    }
}
