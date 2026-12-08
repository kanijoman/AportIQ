package com.aportiq.core.domain

import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Canonical, content-derived identity for a historical backtest dataset.
 * Bar order and BigDecimal scale do not affect the digest.
 */
object BacktestDatasetIntegrity {
    fun canonicalContent(dataset: BacktestDataset): String {
        validate(dataset)
        val manifest = dataset.manifest
        val header = listOf(
            manifest.datasetId, manifest.version, manifest.providerId, manifest.universeVersion,
            manifest.capturedAtEpochMillis.toString(), manifest.priceBasis.name
        ).joinToString(separator = "") { encode(it) }
        val bars = dataset.bars.sortedWith(
            compareBy<BacktestPriceBar> { it.listingId }
                .thenBy { it.openAtEpochMillis }
                .thenBy { it.instrumentId }
                .thenBy { it.currency }
        )
        return buildString {
            append("aportiq-backtest-dataset-v1\n")
            append(header).append('\n')
            bars.forEach { bar ->
                listOf(
                    bar.instrumentId, bar.listingId, bar.currency,
                    bar.openAtEpochMillis.toString(), bar.availableAtEpochMillis.toString(),
                    decimal(bar.openPrice), decimal(bar.availableQuantity)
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
        val actual = fingerprint(dataset)
        require(dataset.manifest.contentFingerprint == actual) {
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
    }

    private fun decimal(value: BigDecimal): String =
        value.stripTrailingZeros().toPlainString().let { if (it == "-0") "0" else it }

    private fun encode(value: String): String = "${value.toByteArray(StandardCharsets.UTF_8).size}:$value"
}
