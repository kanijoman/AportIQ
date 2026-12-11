package com.aportiq.app

import com.aportiq.core.domain.AportIqRiskPolicy
import com.aportiq.core.domain.RiskProfile
import com.aportiq.core.domain.RiskProfileStatus
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import java.math.BigDecimal

/** The editable fields of a portfolio risk profile (#286) as the user types them: percentages, days and counts. */
data class RiskProfileFormInput(
    val maxRiskPerTradePct: String,
    val maxOrderExposurePct: String,
    val maxInstrumentExposurePct: String,
    val maxPortfolioExposurePct: String,
    val maxDailyLossPct: String,
    val maxDrawdownPct: String,
    val maxDataAgeDays: String,
    val maxPriceDeviationBps: String,
    val maxOrdersPerDay: String,
    val active: Boolean
) {
    companion object {
        /** Keeps an unsaved draft across rotation and process death (#300). */
        val Saver: Saver<RiskProfileFormInput, Any> = listSaver(
            save = {
                listOf(
                    it.maxRiskPerTradePct, it.maxOrderExposurePct, it.maxInstrumentExposurePct,
                    it.maxPortfolioExposurePct, it.maxDailyLossPct, it.maxDrawdownPct, it.maxDataAgeDays,
                    it.maxPriceDeviationBps, it.maxOrdersPerDay, it.active
                )
            },
            restore = {
                RiskProfileFormInput(
                    it[0] as String, it[1] as String, it[2] as String, it[3] as String, it[4] as String,
                    it[5] as String, it[6] as String, it[7] as String, it[8] as String, it[9] as Boolean
                )
            }
        )
    }
}

/**
 * Converts the form into the portfolio-wide [RiskProfile] and back. Each field is checked against its shipped ceiling
 * ([AportIqRiskPolicy]) with a message the user can act on; the repository validates again before storing. The order
 * window is not editable: it is the global one, so "orders per day" means what it says.
 */
object RiskProfileForm {
    private const val DAY_MILLIS = 86_400_000L
    private val ceilings = AportIqRiskPolicy.guardrails
    private val atTheCeilings = RiskProfile(
        profileId = "", version = 0, status = RiskProfileStatus.ACTIVE, portfolioId = "", strategyId = null,
        baseCurrency = "", maxRiskPerTradePct = ceilings.maxRiskPerTradePct,
        maxOrderExposurePct = ceilings.maxOrderExposurePct,
        maxInstrumentExposurePct = ceilings.maxInstrumentExposurePct,
        maxPortfolioExposurePct = ceilings.maxPortfolioExposurePct, maxDailyLossPct = ceilings.maxDailyLossPct,
        maxDrawdownPct = ceilings.maxDrawdownPct, maxDataAgeMillis = ceilings.maxDataAgeMillis,
        maxPriceDeviationBps = ceilings.maxPriceDeviationBps, maxOrdersPerWindow = ceilings.maxOrdersPerWindow,
        orderWindowMillis = ceilings.orderWindowMillis, profitTargetPct = null, profitTargetNetOfCosts = true
    )

    fun profileId(portfolioId: String) = "portfolio-$portfolioId"

    /** The current profile, or the shipped ceilings when there is none yet (nothing is stored until saved). */
    fun initial(current: RiskProfile?): RiskProfileFormInput {
        val limits = current ?: atTheCeilings
        return RiskProfileFormInput(
            maxRiskPerTradePct = percent(limits.maxRiskPerTradePct),
            maxOrderExposurePct = percent(limits.maxOrderExposurePct),
            maxInstrumentExposurePct = percent(limits.maxInstrumentExposurePct),
            maxPortfolioExposurePct = percent(limits.maxPortfolioExposurePct),
            maxDailyLossPct = percent(limits.maxDailyLossPct),
            maxDrawdownPct = percent(limits.maxDrawdownPct),
            maxDataAgeDays = (limits.maxDataAgeMillis / DAY_MILLIS).toString(),
            maxPriceDeviationBps = limits.maxPriceDeviationBps.stripTrailingZeros().toPlainString(),
            maxOrdersPerDay = limits.maxOrdersPerWindow.toString(),
            active = limits.status == RiskProfileStatus.ACTIVE
        )
    }

    /** The profile to store; its version is assigned by the repository. */
    fun toProfile(portfolioId: String, baseCurrency: String, input: RiskProfileFormInput) = RiskProfile(
        profileId = profileId(portfolioId),
        version = 0,
        status = if (input.active) RiskProfileStatus.ACTIVE else RiskProfileStatus.DISABLED,
        portfolioId = portfolioId,
        strategyId = null,
        baseCurrency = baseCurrency,
        maxRiskPerTradePct =
            fraction(input.maxRiskPerTradePct, "Riesgo máximo por operación", ceilings.maxRiskPerTradePct),
        maxOrderExposurePct =
            fraction(input.maxOrderExposurePct, "Exposición máxima por orden", ceilings.maxOrderExposurePct),
        maxInstrumentExposurePct = fraction(
            input.maxInstrumentExposurePct, "Exposición máxima por instrumento", ceilings.maxInstrumentExposurePct
        ),
        maxPortfolioExposurePct = fraction(
            input.maxPortfolioExposurePct, "Exposición máxima de la cartera", ceilings.maxPortfolioExposurePct
        ),
        maxDailyLossPct = fraction(input.maxDailyLossPct, "Pérdida diaria máxima", ceilings.maxDailyLossPct),
        maxDrawdownPct = fraction(input.maxDrawdownPct, "Drawdown máximo", ceilings.maxDrawdownPct),
        maxDataAgeMillis = count(input.maxDataAgeDays, "Antigüedad máxima del dato (días)",
            ceilings.maxDataAgeMillis / DAY_MILLIS) * DAY_MILLIS,
        maxPriceDeviationBps = basisPoints(input.maxPriceDeviationBps),
        maxOrdersPerWindow = count(input.maxOrdersPerDay, "Órdenes máximas por día",
            ceilings.maxOrdersPerWindow.toLong()).toInt(),
        orderWindowMillis = ceilings.orderWindowMillis,
        profitTargetPct = null,
        profitTargetNetOfCosts = true
    )

    fun summary(current: RiskProfile?): String = when {
        current == null -> "Sin perfil de riesgo: las propuestas paper se rechazan hasta guardar uno activo."
        current.status != RiskProfileStatus.ACTIVE ->
            "Perfil de riesgo desactivado (versión ${current.version}): las propuestas paper se rechazan."
        else -> "Perfil de riesgo activo, versión ${current.version}. Límites globales: ${AportIqRiskPolicy.VERSION}."
    }

    private fun percent(fraction: BigDecimal) = fraction.movePointRight(2).stripTrailingZeros().toPlainString()

    private fun decimal(text: String, label: String): BigDecimal =
        requireNotNull(text.trim().replace(',', '.').toBigDecimalOrNull()) { "$label: introduce un número" }

    private fun fraction(text: String, label: String, ceiling: BigDecimal): BigDecimal {
        val value = decimal(text, label).movePointLeft(2)
        require(value.signum() > 0 && value <= ceiling) {
            "$label: introduce un valor mayor que 0 y como máximo ${percent(ceiling)} %"
        }
        return value
    }

    private fun basisPoints(text: String): BigDecimal {
        val label = "Desviación máxima de precio (pb)"
        val value = decimal(text, label)
        val ceiling = ceilings.maxPriceDeviationBps
        require(value.signum() >= 0 && value <= ceiling) {
            "$label: introduce un valor entre 0 y ${ceiling.stripTrailingZeros().toPlainString()} pb"
        }
        return value
    }

    private fun count(text: String, label: String, ceiling: Long): Long {
        val value = requireNotNull(text.trim().toLongOrNull()) { "$label: introduce un número entero" }
        require(value in 1..ceiling) { "$label: introduce un valor entre 1 y $ceiling" }
        return value
    }
}
