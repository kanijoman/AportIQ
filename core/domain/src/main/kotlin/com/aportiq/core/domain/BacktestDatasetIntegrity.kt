package com.aportiq.core.domain

import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

object BacktestDatasetIntegrity {
    fun canonicalContent(dataset: BacktestDataset): String {
        validate(dataset)
        val manifest = dataset.manifest
        val header = listOf(manifest.datasetId, manifest.version, manifest.providerId,
            manifest.universeVersion, manifest.capturedAtEpochMillis.toString(),
            manifest.priceBasis.name).joinToString("") { encode(it) }
        val bars = dataset.bars.sortedWith(compareBy<BacktestPriceBar> { it.listingId }
            .thenBy { it.openAtEpochMillis }.thenBy { it.instrumentId }.thenBy { it.currency })
        val actions = dataset.corporateActions.sortedWith(compareBy<BacktestCorporateAction> { it.effectiveAtEpochMillis }
            .thenBy { it.listingId }.thenBy { it.actionId })
        val memberships = dataset.universeMembership.sortedWith(
            compareBy<BacktestUniverseMembership> { it.listingId }
                .thenBy { it.validFromEpochMillis }.thenBy { it.membershipId }
        )
        val hasUniverseMetadata = memberships.isNotEmpty() ||
            manifest.universeBasis != BacktestUniverseBasis.STATIC_UNVERIFIED ||
            manifest.universeCoverageStartAtEpochMillis != null
        return buildString {
            append(when {
                hasUniverseMetadata -> "aportiq-backtest-dataset-v3\n"
                actions.isNotEmpty() -> "aportiq-backtest-dataset-v2\n"
                else -> "aportiq-backtest-dataset-v1\n"
            })
            append(header)
            if (hasUniverseMetadata) {
                listOf(
                    manifest.universeBasis.name,
                    manifest.universeCoverageStartAtEpochMillis?.toString().orEmpty(),
                    manifest.universeCoverageEndExclusiveEpochMillis?.toString().orEmpty()
                ).forEach { append(encode(it)) }
            }
            append('\n')
            bars.forEach { bar ->
                listOf(bar.instrumentId, bar.listingId, bar.currency, bar.openAtEpochMillis.toString(),
                    bar.availableAtEpochMillis.toString(), decimal(bar.openPrice),
                    decimal(bar.availableQuantity)).forEach { append(encode(it)) }
                append('\n')
            }
            actions.forEach { action ->
                val fields = when (action) {
                    is BacktestStockSplit -> listOf("stock-split", action.actionId, action.instrumentId,
                        action.listingId, action.currency, action.effectiveAtEpochMillis.toString(),
                        action.availableAtEpochMillis.toString(), decimal(action.newSharesPerOldShare))
                    is BacktestCashDividend -> listOf("cash-dividend", action.actionId, action.instrumentId,
                        action.listingId, action.currency, action.effectiveAtEpochMillis.toString(),
                        action.availableAtEpochMillis.toString(), action.payableAtEpochMillis.toString(),
                        decimal(action.amountPerShare))
                    is BacktestDelistingSettlement -> listOf("delisting-settlement", action.actionId,
                        action.instrumentId, action.listingId, action.currency,
                        action.effectiveAtEpochMillis.toString(), action.availableAtEpochMillis.toString(),
                        decimal(action.settlementPrice))
                }
                fields.forEach { append(encode(it)) }
                append('\n')
            }
            memberships.forEach { membership ->
                listOf(
                    membership.membershipId, membership.instrumentId, membership.listingId,
                    membership.validFromEpochMillis.toString(),
                    membership.validUntilEpochMillis?.toString().orEmpty(),
                    membership.availableAtEpochMillis.toString()
                ).forEach { append(encode(it)) }
                append('\n')
            }
        }
    }

    fun fingerprint(dataset: BacktestDataset): String =
        "sha256:" + MessageDigest.getInstance("SHA-256")
            .digest(canonicalContent(dataset).toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun seal(dataset: BacktestDataset): BacktestDataset =
        dataset.copy(manifest = dataset.manifest.copy(contentFingerprint = fingerprint(dataset)))

    fun verify(dataset: BacktestDataset) {
        require(dataset.manifest.contentFingerprint == fingerprint(dataset)) {
            "Backtest dataset fingerprint does not match its content"
        }
    }

    private fun validate(dataset: BacktestDataset) {
        require(dataset.bars.isNotEmpty()) { "Backtest dataset cannot be empty" }
        require(dataset.bars.all {
            it.instrumentId.isNotBlank() && it.listingId.isNotBlank() &&
                it.currency.matches(Regex("[A-Z]{3}")) &&
                it.openAtEpochMillis >= 0L && it.availableAtEpochMillis <= it.openAtEpochMillis &&
                it.openPrice.signum() > 0 && it.availableQuantity.signum() >= 0
        }) { "Backtest dataset contains an invalid bar" }
        val keys = dataset.bars.map { Triple(it.listingId, it.openAtEpochMillis, it.instrumentId) }
        require(keys.distinct().size == keys.size) { "Backtest dataset contains duplicate bars" }
        require(dataset.corporateActions.map(BacktestCorporateAction::actionId).distinct().size ==
            dataset.corporateActions.size) { "Backtest dataset contains duplicate corporate action IDs" }
        dataset.corporateActions.forEach { action ->
            require(action.availableAtEpochMillis <= action.effectiveAtEpochMillis) {
                "Corporate action was not available by its effective timestamp"
            }
            require(dataset.bars.any {
                it.instrumentId == action.instrumentId && it.listingId == action.listingId &&
                    it.currency == action.currency
            }) { "Corporate action does not match a dataset listing and currency" }
        }
        require(dataset.universeMembership.map(BacktestUniverseMembership::membershipId).distinct().size ==
            dataset.universeMembership.size) { "Backtest dataset contains duplicate membership IDs" }
        if (dataset.universeMembership.isNotEmpty()) {
            require(dataset.manifest.universeBasis == BacktestUniverseBasis.POINT_IN_TIME_MEMBERSHIP) {
                "Membership history requires the point-in-time universe basis"
            }
        }
        if (dataset.manifest.universeBasis == BacktestUniverseBasis.POINT_IN_TIME_MEMBERSHIP) {
            require(dataset.universeMembership.isNotEmpty()) { "Point-in-time universe history cannot be empty" }
        }
        dataset.universeMembership.forEach { membership ->
            require(dataset.bars.any {
                it.instrumentId == membership.instrumentId && it.listingId == membership.listingId
            }) { "Universe membership does not match a dataset listing" }
        }
        dataset.universeMembership.groupBy { it.instrumentId to it.listingId }.values.forEach { intervals ->
            val ordered = intervals.sortedBy(BacktestUniverseMembership::validFromEpochMillis)
            ordered.zipWithNext().forEach { (first, second) ->
                require(first.validUntilEpochMillis != null &&
                    first.validUntilEpochMillis <= second.validFromEpochMillis) {
                    "Universe membership intervals overlap"
                }
            }
        }
        if (dataset.manifest.universeBasis == BacktestUniverseBasis.POINT_IN_TIME_MEMBERSHIP) {
            dataset.corporateActions.filterIsInstance<BacktestDelistingSettlement>().forEach { delisting ->
                require(dataset.universeMembership.any {
                    it.instrumentId == delisting.instrumentId && it.listingId == delisting.listingId &&
                        it.validUntilEpochMillis == delisting.effectiveAtEpochMillis
                }) {
                    "Delisting timestamp must close its point-in-time universe membership interval"
                }
            }
        }
    }

    private fun decimal(value: BigDecimal): String =
        value.stripTrailingZeros().toPlainString().let { if (it == "-0") "0" else it }

    private fun encode(value: String): String = "${value.toByteArray(StandardCharsets.UTF_8).size}:$value"
}
