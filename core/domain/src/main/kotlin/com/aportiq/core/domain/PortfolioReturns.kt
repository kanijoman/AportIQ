package com.aportiq.core.domain

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * Portfolio value at a reporting boundary. [externalFlowSincePrevious] is the
 * signed sum of deposits (+) and withdrawals (-) occurring after the previous
 * valuation and before this one; the current value already includes those flows.
 */
data class PortfolioValuation(
    val valuationAtEpochMillis: Long,
    val totalEquity: BigDecimal,
    val externalFlowSincePrevious: BigDecimal = BigDecimal.ZERO
)

/** External cash flow as recorded from the portfolio owner's perspective. */
enum class ExternalCashFlowType { DEPOSIT, WITHDRAWAL }

data class PortfolioCashFlow(
    val amount: BigDecimal,
    val occurredAtEpochMillis: Long,
    val type: ExternalCashFlowType
)

/**
 * Calculates time-weighted and money-weighted portfolio returns.
 *
 * TWR links subperiod returns and removes external flows at each valuation
 * boundary. MWR is an annualized XIRR from the owner's perspective: deposits
 * are negative investor cash flows, withdrawals are positive, and terminal
 * portfolio equity is a positive cash flow. XIRR uses actual elapsed days / 365.
 *
 * The MWR solver requires a single sign change in the dated investor cash-flow
 * series (excluding zero values), avoiding ambiguous multiple-root IRRs.
 */
object PortfolioReturnsCalculator {
    private const val MILLIS_PER_DAY = 86_400_000.0
    private const val DAYS_PER_YEAR = 365.0
    private const val RETURN_SCALE = 16
    private const val SOLVER_ITERATIONS = 256
    private const val SOLVER_TOLERANCE = 1e-13
    private const val MAX_EXPONENT = 700.0
    private const val MIN_RATE = -0.999999999
    private val roundingMode = RoundingMode.HALF_EVEN

    fun calculateTwr(valuations: List<PortfolioValuation>): BigDecimal {
        require(valuations.size >= 2) { "TWR requires at least two valuations" }
        require(valuations.first().externalFlowSincePrevious.compareTo(BigDecimal.ZERO) == 0) {
            "The first valuation cannot include a preceding external flow"
        }

        valuations.forEachIndexed { index, valuation ->
            require(valuation.totalEquity.signum() >= 0) { "Portfolio equity cannot be negative" }
            if (index > 0) {
                require(valuation.valuationAtEpochMillis > valuations[index - 1].valuationAtEpochMillis) {
                    "Valuation timestamps must be strictly increasing"
                }
                require(valuations[index - 1].totalEquity.signum() > 0) {
                    "Opening equity for each TWR subperiod must be positive"
                }
            }
        }

        var growthFactor = BigDecimal.ONE
        for (index in 1 until valuations.size) {
            val previous = valuations[index - 1]
            val current = valuations[index]
            val investmentValue = current.totalEquity.subtract(current.externalFlowSincePrevious)
            require(investmentValue.signum() >= 0) {
                "External flows cannot exceed the ending portfolio equity"
            }
            val subperiodFactor = investmentValue.divide(
                previous.totalEquity,
                RETURN_SCALE,
                roundingMode
            )
            growthFactor = growthFactor.multiply(subperiodFactor, MathContext.DECIMAL128)
        }
        return growthFactor.subtract(BigDecimal.ONE)
    }

    fun calculateMwr(
        cashFlows: List<PortfolioCashFlow>,
        terminalValue: BigDecimal,
        terminalAtEpochMillis: Long
    ): BigDecimal {
        require(terminalValue.signum() >= 0) { "Terminal portfolio value cannot be negative" }
        require(cashFlows.isNotEmpty()) { "MWR requires at least one external cash flow" }

        val datedFlows = cashFlows.map { flow ->
            require(flow.amount.signum() > 0) { "External cash flow amount must be positive" }
            require(flow.occurredAtEpochMillis < terminalAtEpochMillis) {
                "External cash flows must precede the terminal valuation"
            }
            val investorAmount = when (flow.type) {
                ExternalCashFlowType.DEPOSIT -> flow.amount.negate()
                ExternalCashFlowType.WITHDRAWAL -> flow.amount
            }
            flow.occurredAtEpochMillis to investorAmount
        }.toMutableList()

        datedFlows += terminalAtEpochMillis to terminalValue
        val aggregated = datedFlows.groupBy({ it.first }, { it.second })
            .map { (timestamp, amounts) -> timestamp to amounts.fold(BigDecimal.ZERO, BigDecimal::add) }
            .filter { it.second.signum() != 0 }
            .sortedBy { it.first }

        require(aggregated.isNotEmpty()) { "MWR requires non-zero cash flows" }
        val signs = aggregated.map { it.second.signum() }.distinct()
        require(signs.size == 2 && signs.first() < 0 && signs.last() > 0) {
            "MWR requires both an investment and a positive return/terminal cash flow"
        }
        val signChanges = aggregated.zipWithNext().count { (left, right) ->
            left.second.signum() != right.second.signum()
        }
        require(signChanges == 1) { "MWR cash flows must have exactly one sign change" }

        val origin = aggregated.first().first
        // Normalize before converting to Double: the NPV solver must not depend
        // on the absolute currency scale (which can underflow or overflow).
        val amountScale = aggregated.maxOf { (_, amount) -> amount.abs() }
        val flows = aggregated.map { (timestamp, amount) ->
            val years = (timestamp - origin) / MILLIS_PER_DAY / DAYS_PER_YEAR
            years to amount.divide(amountScale, MathContext.DECIMAL128).toDouble()
        }

        val logRate = solveLogRate(flows)
        return BigDecimal.valueOf(Math.expm1(logRate)).setScale(RETURN_SCALE, roundingMode).stripTrailingZeros()
    }

    /**
     * Bisection on x = ln(1 + rate): the NPV is then a sum of `amount * exp(-years * x)`, which
     * stays finite for any horizon because the bracket is capped so that `years * x` never
     * exceeds [MAX_EXPONENT] (a plain `(1 + rate)^years` underflows to 0 beyond ~34 years).
     */
    private fun solveLogRate(flows: List<Pair<Double, Double>>): Double {
        fun npv(logRate: Double): Double = flows.sumOf { (years, amount) -> amount * exp(-years * logRate) }

        val horizon = max(flows.maxOf { it.first }, 1.0)
        val cap = MAX_EXPONENT / horizon
        var low = max(ln(1.0 + MIN_RATE), -cap)
        var high = min(ln(2.0), cap)
        val lowValue = npv(low)
        var highValue = npv(high)
        while (high < cap && (lowValue < 0.0) == (highValue < 0.0)) {
            high = min(high * 2.0, cap)
            highValue = npv(high)
        }
        require(
            lowValue.isFinite() && highValue.isFinite() && (lowValue < 0.0) != (highValue < 0.0)
        ) {
            "Unable to bracket a valid MWR for the supplied cash flows"
        }
        val lowIsNegative = lowValue < 0.0
        repeat(SOLVER_ITERATIONS) {
            if (high - low < SOLVER_TOLERANCE) return (low + high) / 2.0
            val middle = (low + high) / 2.0
            if ((npv(middle) < 0.0) == lowIsNegative) low = middle else high = middle
        }
        return (low + high) / 2.0
    }
}
