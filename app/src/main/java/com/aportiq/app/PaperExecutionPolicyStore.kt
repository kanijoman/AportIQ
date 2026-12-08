package com.aportiq.app

import android.content.Context
import android.content.SharedPreferences
import com.aportiq.core.domain.PaperExecutionPolicy
import java.math.BigDecimal

class PaperExecutionPolicyStore(
    private val preferences: SharedPreferences
) {
    constructor(context: Context) : this(
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    )

    fun read(): PaperExecutionPolicy? {
        val maxAge = preferences.getLong(KEY_MAX_AGE, 0L)
        val slippage = preferences.getString(KEY_SLIPPAGE, null) ?: return null
        val fixedFee = preferences.getString(KEY_FIXED_FEE, null) ?: return null
        val proportionalFee = preferences.getString(KEY_PROPORTIONAL_FEE, null) ?: return null
        return runCatching {
            PaperExecutionPolicy(
                maxQuoteAgeMillis = maxAge,
                slippageBps = BigDecimal(slippage),
                fixedFee = BigDecimal(fixedFee),
                proportionalFeeRate = BigDecimal(proportionalFee)
            ).also(::validate)
        }.getOrNull()
    }

    fun save(policy: PaperExecutionPolicy) {
        validate(policy)
        check(
            preferences.edit()
                .putLong(KEY_MAX_AGE, policy.maxQuoteAgeMillis)
                .putString(KEY_SLIPPAGE, policy.slippageBps.toPlainString())
                .putString(KEY_FIXED_FEE, policy.fixedFee.toPlainString())
                .putString(KEY_PROPORTIONAL_FEE, policy.proportionalFeeRate.toPlainString())
                .commit()
        ) { "Unable to persist paper execution policy" }
    }

    fun clear() {
        check(preferences.edit().clear().commit()) { "Unable to clear paper execution policy" }
    }

    private fun validate(policy: PaperExecutionPolicy) {
        require(policy.maxQuoteAgeMillis in 1_000L..20L * 60L * 1_000L) {
            "Maximum quote age must be between one second and twenty minutes for delayed US quotes"
        }
        require(policy.slippageBps.signum() >= 0 && policy.slippageBps < BigDecimal("10000")) {
            "Slippage must be non-negative and below 10000 bps"
        }
        require(policy.fixedFee.signum() >= 0) { "Fixed fee cannot be negative" }
        require(policy.proportionalFeeRate.signum() >= 0 && policy.proportionalFeeRate <= BigDecimal.ONE) {
            "Proportional fee rate must be between zero and one"
        }
    }

    private companion object {
        const val PREFERENCES_NAME = "aportiq_paper_execution_policy"
        const val KEY_MAX_AGE = "max_quote_age_millis"
        const val KEY_SLIPPAGE = "slippage_bps"
        const val KEY_FIXED_FEE = "fixed_fee"
        const val KEY_PROPORTIONAL_FEE = "proportional_fee_rate"
    }
}
