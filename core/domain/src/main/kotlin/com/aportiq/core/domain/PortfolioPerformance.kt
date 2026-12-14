package com.aportiq.core.domain

import java.math.BigDecimal
import java.math.RoundingMode

enum class MarketPriceBasis { RAW, SPLIT_ADJUSTED, TOTAL_RETURN_ADJUSTED, UNKNOWN }

/**
 * A point-in-time market observation. RAW prices are required for portfolio
 * valuation because ledger quantities represent actual units held.
 */
data class MarketPriceObservation(
    val instrumentId: String,
    val currency: String,
    val price: BigDecimal,
    val observedAtEpochMillis: Long,
    val source: String,
    val basis: MarketPriceBasis = MarketPriceBasis.RAW,
    /** When this observation became available to AportIQ; defaults for legacy callers. */
    val receivedAtEpochMillis: Long = observedAtEpochMillis,
    /** Explicit market listing; null is reserved for legacy observations. */
    val listingId: String? = null,
    /** Units traded in the session (EOD bars); null when the provider gave none. */
    val volume: BigDecimal? = null
)

/**
 * FX rate convention: one unit of baseCurrency equals [rate] units of
 * quoteCurrency. The observation is never assumed to be valid before its
 * timestamp or beyond the caller's maximum age.
 */
enum class FxRateType { REFERENCE, MID, BID, ASK, EXECUTION }

enum class FxConversionPurpose { VALUATION, TRANSACTION }

/**
 * Versioned, deterministic FX selection rules.
 *
 * The newest point-in-time observation wins first. At the same observation
 * time, rate-type priority wins, followed by configured source priority.
 * Unlisted sources are ordered lexicographically. For an identical source/type
 * revision, the latest received revision wins; direct pairs win the final tie.
 */
data class FxRateSelectionPolicy(
    val version: String,
    val valuationRateTypePriority: List<FxRateType>,
    val transactionRateTypePriority: List<FxRateType>,
    val sourcePriority: List<String> = emptyList()
) {
    init {
        require(version.isNotBlank()) { "FX selection policy version is required" }
        require(valuationRateTypePriority.isNotEmpty() &&
            valuationRateTypePriority.distinct().size == valuationRateTypePriority.size
        ) { "Valuation FX rate-type priority must be non-empty and unique" }
        require(transactionRateTypePriority.isNotEmpty() &&
            transactionRateTypePriority.distinct().size == transactionRateTypePriority.size
        ) { "Transaction FX rate-type priority must be non-empty and unique" }
        require(sourcePriority.all { it.isNotBlank() } &&
            sourcePriority.distinct().size == sourcePriority.size
        ) { "FX source priority must contain unique non-blank source IDs" }
    }

    internal fun rateTypeRank(type: FxRateType, purpose: FxConversionPurpose): Int? =
        (if (purpose == FxConversionPurpose.VALUATION) {
            valuationRateTypePriority
        } else {
            transactionRateTypePriority
        }).indexOf(type).takeIf { it >= 0 }

    internal fun sourceRank(source: String): Int =
        sourcePriority.indexOf(source).let { if (it >= 0) it else sourcePriority.size }

    companion object {
        /** Reporting uses reference/mid; ledger event conversion prefers execution rates. */
        val DEFAULT = FxRateSelectionPolicy(
            version = "fx-selection-v1",
            valuationRateTypePriority = listOf(FxRateType.REFERENCE, FxRateType.MID),
            transactionRateTypePriority = listOf(
                FxRateType.EXECUTION,
                FxRateType.REFERENCE,
                FxRateType.MID
            )
        )
    }
}

data class FxObservation(
    val baseCurrency: String,
    val quoteCurrency: String,
    val rate: BigDecimal,
    val observedAtEpochMillis: Long,
    /** Stable provider/source identifier, not a display label. */
    val source: String,
    val rateType: FxRateType = FxRateType.REFERENCE,
    /** When this observation became available to AportIQ; must be supplied by the adapter. */
    val receivedAtEpochMillis: Long
)

/** Base-currency market value of one held listing at a valuation instant. */
data class PositionExposureValue(
    val instrumentId: String,
    val listingId: String?,
    val quoteCurrency: String,
    val marketValueBase: BigDecimal
)

/** Base-currency value of cash held in its original currency. */
data class CashExposureValue(
    val currency: String,
    val marketValueBase: BigDecimal
)

data class PortfolioPerformanceSnapshot(
    val baseCurrency: String,
    val valuationAtEpochMillis: Long,
    /** Version of the FX selection policy used to produce this snapshot. */
    val fxSelectionPolicyVersion: String,
    val cashValueBase: BigDecimal,
    val marketValueBase: BigDecimal,
    val totalEquityBase: BigDecimal,
    /** Acquisition cost translated at each buy's FX timestamp, including buy fees. */
    val openCostBasisBase: BigDecimal,
    /** Net sale proceeds translated at sale FX less the sold units' historical base cost. */
    val realizedPnlBase: BigDecimal,
    /** Current market value translated at valuation FX less historical base cost. */
    val unrealizedPnlBase: BigDecimal,
    /** Informational only: already reflected in cost basis and net sale proceeds. Do not subtract again. */
    val feesBase: BigDecimal,
    /** Signed external deposits (+) and withdrawals (-), translated at their event FX timestamps. */
    val externalFlowsBase: BigDecimal,
    val marketDataUsed: List<MarketPriceObservation>,
    val fxDataUsed: List<FxObservation>,
    /** Complete position-level exposure values, retaining listing identity and quote currency. */
    val positionExposuresBase: List<PositionExposureValue> = emptyList(),
    /** Cash exposure split by original currency, already converted to base currency. */
    val cashExposuresBase: List<CashExposureValue> = emptyList(),
    /** The subset of [fxDataUsed] that converted cash and positions at the valuation instant (#288). */
    val valuationFxDataUsed: List<FxObservation> = emptyList()
) {
    /** Security P&L, excluding FX changes on cash balances. */
    val securityPnlBase: BigDecimal get() = realizedPnlBase.add(unrealizedPnlBase)

    /** Total cumulative gain/loss after removing external flows at their event-date FX values. */
    val totalPnlBase: BigDecimal get() = totalEquityBase.subtract(externalFlowsBase)

    /** Residual cash/FX contribution needed to reconcile total P&L with security P&L. */
    val cashAndFxContributionBase: BigDecimal get() = totalPnlBase.subtract(securityPnlBase)

    /** Compatibility shorthand for the total portfolio gain/loss, not a return percentage. */
    val investmentPnlBase: BigDecimal get() = totalPnlBase
}

/**
 * Point-in-time valuation and P&L calculation over the append-only ledger.
 *
 * FX observations are used directly or inversely; no synthetic triangulation
 * is performed. Realized P&L and fees use FX available at the transaction
 * timestamp; open acquisition cost uses each buy's historical FX. Cash and
 * market value use FX available at valuation time. External flows are converted
 * at their own timestamps and excluded from total P&L. TWR/MWR and benchmark-
 * relative returns are separate reporting concerns.
 */
object PortfolioPerformanceCalculator {
    private val roundingMode = RoundingMode.HALF_EVEN
    private const val FX_SCALE = 16

    internal data class FxConversion(
        val value: BigDecimal,
        val observation: FxObservation?
    )

    private data class FxCandidate(
        val observation: FxObservation,
        val inverse: Boolean,
        val rateTypeRank: Int,
        val sourceRank: Int,
        val directionRank: Int
    )

    private data class PositionIdentity(
        val attribution: AccountAttribution,
        val brokerAccountId: String?,
        val instrumentId: String,
        val listingId: String?
    )

    private data class FxObservationIdentity(
        val baseCurrency: String,
        val quoteCurrency: String,
        val observedAtEpochMillis: Long,
        val receivedAtEpochMillis: Long,
        val source: String,
        val rateType: FxRateType
    )

    /** Units of [toCurrency] per unit of [fromCurrency], selected exactly as a valuation would (#288). */
    fun valuationRate(
        fromCurrency: String,
        toCurrency: String,
        atEpochMillis: Long,
        maxDataAgeMillis: Long,
        fxObservations: List<FxObservation>,
        fxSelectionPolicy: FxRateSelectionPolicy = FxRateSelectionPolicy.DEFAULT
    ): BigDecimal = if (fromCurrency == toCurrency) {
        BigDecimal.ONE
    } else {
        convertCurrency(
            BigDecimal.ONE, fromCurrency, toCurrency, atEpochMillis, maxDataAgeMillis,
            fxObservations, fxSelectionPolicy, FxConversionPurpose.VALUATION
        ).value
    }

    fun calculate(
        events: List<LedgerEvent>,
        marketPrices: List<MarketPriceObservation>,
        fxObservations: List<FxObservation>,
        baseCurrency: String,
        valuationAtEpochMillis: Long,
        maxDataAgeMillis: Long,
        fxSelectionPolicy: FxRateSelectionPolicy = FxRateSelectionPolicy.DEFAULT
    ): PortfolioPerformanceSnapshot {
        requireCurrency(baseCurrency)
        require(maxDataAgeMillis >= 0) { "Maximum data age cannot be negative" }

        validateMarketPrices(marketPrices)
        validateFxObservations(fxObservations)

        val asOfEvents = events.filter { it.occurredAtEpochMillis <= valuationAtEpochMillis }
        val projection = LedgerProjector.projectDetailed(asOfEvents)
        val reversedIds = asOfEvents.filter { it.reversesEventId != null }
            .flatMap { listOf(it.id, requireNotNull(it.reversesEventId)) }
            .toSet()
        val effectiveEvents = asOfEvents.filterNot { it.id.isNotBlank() && it.id in reversedIds }
            .sortedBy { it.occurredAtEpochMillis }

        val usedPrices = mutableListOf<MarketPriceObservation>()
        val usedFx = linkedSetOf<FxObservation>()
        val valuationFx = linkedSetOf<FxObservation>()

        fun convert(
            amount: BigDecimal,
            currency: String,
            at: Long,
            purpose: FxConversionPurpose
        ): BigDecimal {
            if (amount.signum() == 0 || currency == baseCurrency) return amount
            val conversion = convertCurrency(
                amount, currency, baseCurrency, at, maxDataAgeMillis,
                fxObservations, fxSelectionPolicy, purpose,
                knownAtEpochMillis = at,
                fallbackKnownAtEpochMillis =
                    if (purpose == FxConversionPurpose.TRANSACTION) valuationAtEpochMillis else null
            )
            conversion.observation?.let(usedFx::add)
            if (purpose == FxConversionPurpose.VALUATION) conversion.observation?.let(valuationFx::add)
            return conversion.value
        }

        // Position basis is tracked per account, not pooled across accounts:
        // selling from one broker must not consume another broker's cost basis.
        // Legacy trades share an explicit unattributed bucket.
        val positionCostBaseByAccount = mutableMapOf<PositionIdentity, BigDecimal>()
        val quantityByAccount = mutableMapOf<PositionIdentity, BigDecimal>()
        var realizedPnlBase = BigDecimal.ZERO
        var feesBase = BigDecimal.ZERO
        var externalFlowsBase = BigDecimal.ZERO

        effectiveEvents.forEach { event ->
            when (event.type) {
                LedgerType.BUY -> {
                    val instrumentId = requireNotNull(event.instrumentId)
                    val key = PositionIdentity(event.accountAttribution, event.brokerAccountId, instrumentId, event.listingId)
                    val costLocal = event.quantity.multiply(event.unitPrice).add(event.fee)
                    val costBase = convert(
                        costLocal,
                        event.currency,
                        event.occurredAtEpochMillis,
                        FxConversionPurpose.TRANSACTION
                    )
                    positionCostBaseByAccount[key] =
                        (positionCostBaseByAccount[key] ?: BigDecimal.ZERO).add(costBase)
                    quantityByAccount[key] =
                        (quantityByAccount[key] ?: BigDecimal.ZERO).add(event.quantity)
                    feesBase = feesBase.add(
                        convert(event.fee, event.currency, event.occurredAtEpochMillis, FxConversionPurpose.TRANSACTION)
                    )
                }
                LedgerType.SELL -> {
                    val instrumentId = requireNotNull(event.instrumentId)
                    val key = PositionIdentity(event.accountAttribution, event.brokerAccountId, instrumentId, event.listingId)
                    val oldQuantity = quantityByAccount[key]
                        ?: throw LedgerException("Cannot calculate realized P&L for an unowned instrument in this account")
                    val oldCostBase = positionCostBaseByAccount.getValue(key)
                    val remaining = oldQuantity.subtract(event.quantity)
                    val removedCostBase = if (remaining.signum() == 0) oldCostBase else
                        oldCostBase.multiply(event.quantity)
                            .divide(oldQuantity, LedgerProjector.AVERAGE_COST_SCALE, roundingMode)
                    val netProceedsBase = convert(
                        event.cashAmount, event.currency, event.occurredAtEpochMillis,
                        FxConversionPurpose.TRANSACTION
                    )
                    realizedPnlBase = realizedPnlBase.add(netProceedsBase.subtract(removedCostBase))
                    quantityByAccount[key] = remaining
                    positionCostBaseByAccount[key] =
                        if (remaining.signum() == 0) BigDecimal.ZERO else oldCostBase.subtract(removedCostBase)
                    feesBase = feesBase.add(
                        convert(event.fee, event.currency, event.occurredAtEpochMillis, FxConversionPurpose.TRANSACTION)
                    )
                }
                LedgerType.DEPOSIT, LedgerType.WITHDRAWAL -> {
                    externalFlowsBase = externalFlowsBase.add(
                        convert(
                            event.cashAmount,
                            event.currency,
                            event.occurredAtEpochMillis,
                            FxConversionPurpose.TRANSACTION
                        )
                    )
                }
                LedgerType.TRANSFER_OUT, LedgerType.TRANSFER_IN -> Unit
            }
        }

        val openCostBasisBase = positionCostBaseByAccount.values.fold(BigDecimal.ZERO, BigDecimal::add)

        val cashExposuresBase = projection.consolidated.cashByCurrency.entries
            .sortedBy { it.key }
            .map { (currency, amount) ->
                CashExposureValue(
                    currency = currency,
                    marketValueBase = convert(
                        amount, currency, valuationAtEpochMillis, FxConversionPurpose.VALUATION
                    )
                )
            }
        val cashValueBase = cashExposuresBase.fold(BigDecimal.ZERO) { total, exposure ->
            total.add(exposure.marketValueBase)
        }

        var marketValueBase = BigDecimal.ZERO
        val positionExposuresBase = mutableListOf<PositionExposureValue>()
        projection.consolidated.positions.values
            .sortedWith(compareBy({ it.instrumentId }, { it.listingId ?: "" }))
            .forEach { position ->
            val held = marketPrices.asSequence().filter {
                it.instrumentId == position.instrumentId &&
                    it.listingId == position.listingId &&
                    it.currency == position.currency
            }
            val price = MarketPriceSelection.latestRaw(held, valuationAtEpochMillis)
                ?: throw LedgerException("Missing RAW market price for ${position.instrumentId} listing ${position.listingId ?: "legacy"} at valuation time")
            if (valuationAtEpochMillis - price.observedAtEpochMillis > maxDataAgeMillis) {
                throw LedgerException("Market price for ${position.instrumentId} listing ${position.listingId ?: "legacy"} is stale")
            }
            usedPrices += price
            val marketValue = position.quantity.multiply(price.price)
            val marketValueBaseForPosition = convert(
                marketValue, position.currency, valuationAtEpochMillis, FxConversionPurpose.VALUATION
            )
            positionExposuresBase += PositionExposureValue(
                instrumentId = position.instrumentId,
                listingId = position.listingId,
                quoteCurrency = position.currency,
                marketValueBase = marketValueBaseForPosition
            )
            marketValueBase = marketValueBase.add(marketValueBaseForPosition)
        }

        val unrealizedPnlBase = marketValueBase.subtract(openCostBasisBase)
        val totalEquityBase = cashValueBase.add(marketValueBase)

        return PortfolioPerformanceSnapshot(
            baseCurrency = baseCurrency,
            valuationAtEpochMillis = valuationAtEpochMillis,
            fxSelectionPolicyVersion = fxSelectionPolicy.version,
            cashValueBase = cashValueBase,
            marketValueBase = marketValueBase,
            totalEquityBase = totalEquityBase,
            openCostBasisBase = openCostBasisBase,
            realizedPnlBase = realizedPnlBase,
            unrealizedPnlBase = unrealizedPnlBase,
            feesBase = feesBase,
            externalFlowsBase = externalFlowsBase,
            marketDataUsed = usedPrices.distinctBy { Triple(it.instrumentId, it.listingId, it.currency) },
            fxDataUsed = usedFx.toList(),
            positionExposuresBase = positionExposuresBase,
            cashExposuresBase = cashExposuresBase,
            valuationFxDataUsed = valuationFx.toList()
        )
    }

    /**
     * Bitemporal selection: the rate must have been observed by [at] (the event or valuation
     * time) and known by [knownAtEpochMillis]. The strict selection (`knownAt == at`) always wins,
     * so a rate backfilled later never restates an operation already priced. Only when the
     * strict selection finds nothing, historical accounting of an operation retries with
     * [fallbackKnownAtEpochMillis] (the valuation time), so a rate received after the operation
     * but before the valuation still prices it instead of blocking every snapshot.
     */
    internal fun convertCurrency(
        amount: BigDecimal,
        fromCurrency: String,
        toCurrency: String,
        at: Long,
        maxAgeMillis: Long,
        observations: List<FxObservation>,
        policy: FxRateSelectionPolicy,
        purpose: FxConversionPurpose,
        knownAtEpochMillis: Long = at,
        fallbackKnownAtEpochMillis: Long? = null
    ): FxConversion {
        val candidate = selectFxCandidate(
            fromCurrency, toCurrency, at, maxAgeMillis, observations, policy, purpose, knownAtEpochMillis
        ) ?: fallbackKnownAtEpochMillis?.let {
            selectFxCandidate(fromCurrency, toCurrency, at, maxAgeMillis, observations, policy, purpose, it)
        } ?: throw LedgerException("Missing fresh FX observation for $fromCurrency/$toCurrency at $at")
        val observation = candidate.observation
        val converted = if (candidate.inverse) {
            amount.divide(observation.rate, FX_SCALE, roundingMode)
        } else {
            amount.multiply(observation.rate)
        }
        return FxConversion(converted, observation)
    }

    private fun selectFxCandidate(
        fromCurrency: String,
        toCurrency: String,
        at: Long,
        maxAgeMillis: Long,
        observations: List<FxObservation>,
        policy: FxRateSelectionPolicy,
        purpose: FxConversionPurpose,
        knownAtEpochMillis: Long
    ): FxCandidate? =
        observations.asSequence()
            .filter { it.observedAtEpochMillis <= at && it.receivedAtEpochMillis <= knownAtEpochMillis }
            .filter { at - it.observedAtEpochMillis <= maxAgeMillis }
            .mapNotNull { observation ->
                val typeRank = policy.rateTypeRank(observation.rateType, purpose) ?: return@mapNotNull null
                when {
                    observation.baseCurrency == fromCurrency && observation.quoteCurrency == toCurrency ->
                        FxCandidate(observation, false, typeRank, policy.sourceRank(observation.source), 0)
                    observation.baseCurrency == toCurrency && observation.quoteCurrency == fromCurrency ->
                        FxCandidate(observation, true, typeRank, policy.sourceRank(observation.source), 1)
                    else -> null
                }
            }
            .sortedWith(
                compareByDescending<FxCandidate> { it.observation.observedAtEpochMillis }
                    .thenBy { it.rateTypeRank }
                    .thenBy { it.sourceRank }
                    .thenBy { it.observation.source }
                    .thenByDescending { it.observation.receivedAtEpochMillis }
                    .thenBy { it.directionRank }
            )
            .firstOrNull()

    private fun validateMarketPrices(observations: List<MarketPriceObservation>) {
        observations.forEach {
            require(it.instrumentId.isNotBlank()) { "Market price instrument ID is required" }
            requireCurrency(it.currency)
            require(it.price.signum() > 0) { "Market price must be positive" }
            require(it.source.isNotBlank()) { "Market price source is required" }
        }
        // Revisions and other bases of a session are legitimate; prices identical in every key are a conflict.
        val keys = observations.map {
            listOf(it.instrumentId, it.listingId, it.currency, it.observedAtEpochMillis, it.receivedAtEpochMillis)
                .plus(it.basis)
        }
        require(keys.size == keys.toSet().size) {
            "Conflicting market prices for the same instrument, session, revision and basis"
        }
    }

    private fun validateFxObservations(observations: List<FxObservation>) {
        observations.forEach {
            requireCurrency(it.baseCurrency)
            requireCurrency(it.quoteCurrency)
            require(it.baseCurrency != it.quoteCurrency) { "FX currencies must differ" }
            require(it.rate.signum() > 0) { "FX rate must be positive" }
            require(it.source.isNotBlank()) { "FX source is required" }
            require(it.observedAtEpochMillis >= 0L) { "FX observation timestamp is invalid" }
            require(it.receivedAtEpochMillis >= it.observedAtEpochMillis) {
                "FX received timestamp cannot predate its observation"
            }
        }
        val keys = observations.map {
            FxObservationIdentity(
                it.baseCurrency,
                it.quoteCurrency,
                it.observedAtEpochMillis,
                it.receivedAtEpochMillis,
                it.source,
                it.rateType
            )
        }
        require(keys.size == keys.toSet().size) {
            "Duplicate FX observation with the same pair, timestamps, source and rate type"
        }
    }

    private fun requireCurrency(currency: String) {
        require(currency.matches(Regex("[A-Z]{3}"))) { "Invalid currency: $currency" }
    }
}


/**
 * An authoritative exception to an exchange's normal session calendar.
 * The operator bulletin is required because a government decree alone does
 * not establish the exchange's operational session hours.
 */
enum class MarketSessionOverrideType { FULL_CLOSURE, EARLY_CLOSE, SUSPENSION }

data class MarketSessionOverride(
    val id: String,
    /** ISO 10383 MIC of the market (e.g. XNYS): the only key, in the EOD and paper paths alike. */
    val exchangeCode: String,
    val sessionDate: java.time.LocalDate,
    val type: MarketSessionOverrideType,
    /** Local exchange time of the final session close; null means no reliable final close. */
    val finalCloseTimeLocal: java.time.LocalTime?,
    val operatorBulletinUrl: String,
    val governmentDecreeUrl: String? = null,
    val announcedAtEpochMillis: Long,
    val recordedAtEpochMillis: Long
) {
    init {
        require(id.isNotBlank()) { "Market session override ID is required" }
        require(exchangeCode.matches(Regex("[A-Z0-9]{4}"))) { "Market session override must name the market MIC" }
        require(operatorBulletinUrl.startsWith("https://")) {
            "An official HTTPS market-operator bulletin is required"
        }
        require(governmentDecreeUrl == null || governmentDecreeUrl.startsWith("https://")) {
            "Government decree URL must use HTTPS"
        }
        require(announcedAtEpochMillis >= 0L && recordedAtEpochMillis >= announcedAtEpochMillis) {
            "Market session override timestamps are invalid"
        }
        when (type) {
            MarketSessionOverrideType.FULL_CLOSURE ->
                require(finalCloseTimeLocal == null) { "A full closure cannot have a final close time" }
            MarketSessionOverrideType.EARLY_CLOSE ->
                require(finalCloseTimeLocal != null) { "An early close requires its official close time" }
            MarketSessionOverrideType.SUSPENSION -> Unit
        }
    }
}


data class CurrencyPortfolioValuation(
    val currency: String,
    val cash: BigDecimal,
    val positionsMarketValue: BigDecimal
) {
    val totalEquity: BigDecimal get() = cash.add(positionsMarketValue)
}

data class PortfolioMarketValuation(
    val byCurrency: Map<String, CurrencyPortfolioValuation>,
    val missingPriceListingIds: Set<String>
)

/**
 * Values positions only against fresh RAW observations for the exact listing,
 * instrument and trading currency. It deliberately keeps currency totals
 * separate: no implicit FX conversion is performed.
 */
object PortfolioMarketValuationCalculator {
    fun calculate(
        snapshot: PortfolioSnapshot,
        observations: List<MarketPriceObservation>,
        asOfEpochMillis: Long,
        maxAgeMillis: Long
    ): PortfolioMarketValuation {
        require(asOfEpochMillis >= 0L) { "Valuation timestamp cannot be negative" }
        require(maxAgeMillis >= 0L) { "Maximum market price age cannot be negative" }

        val eligible = observations.filter { observation ->
            observation.listingId != null &&
                observation.instrumentId.isNotBlank() &&
                observation.currency.matches(Regex("[A-Z]{3}")) &&
                observation.price.signum() > 0 &&
                observation.observedAtEpochMillis >= (asOfEpochMillis - maxAgeMillis).coerceAtLeast(0L) &&
                observation.receivedAtEpochMillis >= observation.observedAtEpochMillis
        }.groupBy { Triple(it.instrumentId, it.listingId, it.currency) }
            .mapNotNull { (key, prices) ->
                MarketPriceSelection.latestRaw(prices.asSequence(), asOfEpochMillis)?.let { key to it }
            }.toMap()

        val cashByCurrency = snapshot.cashByCurrency.toMutableMap()
        val marketValueByCurrency = mutableMapOf<String, BigDecimal>()
        val missing = linkedSetOf<String>()

        snapshot.positions.forEach { (positionKey, position) ->
            val listingId = position.listingId
            val observation = listingId?.let {
                eligible[Triple(position.instrumentId, it, position.currency)]
            }
            if (observation == null) {
                missing += listingId ?: positionKey
            } else {
                val marketValue = position.quantity.multiply(observation.price)
                marketValueByCurrency[position.currency] =
                    (marketValueByCurrency[position.currency] ?: BigDecimal.ZERO).add(marketValue)
            }
        }

        val currencies = (cashByCurrency.keys + marketValueByCurrency.keys).toSortedSet()
        val valuations = currencies.associateWith { currency ->
            CurrencyPortfolioValuation(
                currency = currency,
                cash = cashByCurrency[currency] ?: BigDecimal.ZERO,
                positionsMarketValue = marketValueByCurrency[currency] ?: BigDecimal.ZERO
            )
        }
        return PortfolioMarketValuation(valuations, missing)
    }
}
