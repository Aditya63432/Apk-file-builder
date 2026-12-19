package com.marketmind.ai

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

data class Greeks(
    val price: Double,
    val delta: Double,
    val gamma: Double,
    val thetaPerDay: Double, // premium change per calendar day (negative for buyers)
    val vegaPer1: Double,    // premium change per 1 volatility point
    val d2: Double,
)

/** Black-Scholes (European, no dividends) for index options. Theoretical values only. */
object Options {
    const val RATE = 0.065

    private fun erf(x: Double): Double {
        // Abramowitz and Stegun 7.1.26
        val sign = if (x < 0) -1.0 else 1.0
        val ax = abs(x)
        val t = 1.0 / (1.0 + 0.3275911 * ax)
        val y = 1.0 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t * exp(-ax * ax)
        return sign * y
    }

    fun cdf(x: Double): Double = 0.5 * (1.0 + erf(x / sqrt(2.0)))
    private fun pdf(x: Double): Double = exp(-0.5 * x * x) / sqrt(2.0 * Math.PI)

    /** t in years, vol as a fraction (0.15 = 15%). */
    fun bs(call: Boolean, s: Double, k: Double, t: Double, vol: Double, r: Double = RATE): Greeks {
        if (t <= 0.0 || vol <= 0.0) {
            val intrinsic = max(0.0, if (call) s - k else k - s)
            val delta = when {
                call && s > k -> 1.0
                !call && s < k -> -1.0
                else -> 0.0
            }
            return Greeks(intrinsic, delta, 0.0, 0.0, 0.0, 0.0)
        }
        val sq = sqrt(t)
        val d1 = (ln(s / k) + (r + 0.5 * vol * vol) * t) / (vol * sq)
        val d2 = d1 - vol * sq
        val disc = exp(-r * t)
        val price = if (call) s * cdf(d1) - k * disc * cdf(d2) else k * disc * cdf(-d2) - s * cdf(-d1)
        val delta = if (call) cdf(d1) else cdf(d1) - 1.0
        val gamma = pdf(d1) / (s * vol * sq)
        val thetaYear = if (call) -s * pdf(d1) * vol / (2 * sq) - r * k * disc * cdf(d2)
        else -s * pdf(d1) * vol / (2 * sq) + r * k * disc * cdf(-d2)
        val vega = s * pdf(d1) * sq
        return Greeks(price, delta, gamma, thetaYear / 365.0, vega / 100.0, d2)
    }

    /** Implied volatility (fraction) from a market premium, by bisection. Null if the premium is not achievable. */
    fun impliedVol(call: Boolean, s: Double, k: Double, t: Double, premium: Double): Double? {
        if (t <= 0.0 || premium <= 0.0) return null
        var lo = 0.01
        var hi = 3.0
        if (bs(call, s, k, t, lo).price > premium || bs(call, s, k, t, hi).price < premium) return null
        repeat(60) {
            val mid = (lo + hi) / 2
            if (bs(call, s, k, t, mid).price < premium) lo = mid else hi = mid
        }
        return (lo + hi) / 2
    }

    /** Probability (risk-neutral approximation) that the underlying finishes beyond the buyer's breakeven at expiry. */
    fun probProfitAtExpiry(call: Boolean, s: Double, k: Double, t: Double, vol: Double, premium: Double): Double {
        if (t <= 0.0 || vol <= 0.0) return 0.0
        val be = if (call) k + premium else k - premium
        val sq = sqrt(t)
        val d2 = (ln(s / be) + (RATE - 0.5 * vol * vol) * t) / (vol * sq)
        return if (call) cdf(d2) else cdf(-d2)
    }

    fun strikeStep(isBank: Boolean) = if (isBank) 100.0 else 50.0
}
