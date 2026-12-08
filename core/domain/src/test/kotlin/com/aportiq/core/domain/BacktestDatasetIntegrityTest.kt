package com.aportiq.core.domain

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BacktestDatasetIntegrityTest {
    private fun dataset() = BacktestDataset(
        BacktestDatasetManifest("daily-us", "v1", "provider", "universe-v1", 10L,
            BacktestPriceBasis.RAW_OPEN, "placeholder"),
        listOf(
            BacktestPriceBar("i2", "l2", "USD", 20L, 20L, BigDecimal("12.50"), BigDecimal("200")),
            BacktestPriceBar("i1", "l1", "EUR", 10L, 10L, BigDecimal("1.0"), BigDecimal("100"))
        )
    )

    @Test fun canonicalFingerprintIsIndependentOfBarInputOrderAndDecimalScale() {
        val first = dataset()
        val reordered = first.copy(bars = first.bars.reversed())
        assertEquals(BacktestDatasetIntegrity.fingerprint(first), BacktestDatasetIntegrity.fingerprint(reordered))
        assertEquals(BacktestDatasetIntegrity.canonicalContent(first),
            BacktestDatasetIntegrity.canonicalContent(reordered))
    }

    @Test fun verifiesFingerprintAndRejectsTamperedBars() {
        val original = dataset()
        val sealed = BacktestDatasetIntegrity.seal(original)
        BacktestDatasetIntegrity.verify(sealed)
        val tampered = sealed.copy(bars = sealed.bars.map {
            if (it.instrumentId == "i1") it.copy(openPrice = BigDecimal("2")) else it
        })
        assertThrows(IllegalArgumentException::class.java) { BacktestDatasetIntegrity.verify(tampered) }
    }
}
