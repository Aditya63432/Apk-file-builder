package com.marketmind.ai

import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

val IST: ZoneId = ZoneId.of("Asia/Kolkata")

data class Sim(val pTarget: Double, val pStop: Double, val pNeither: Double, val expectedR: Double)

data class RiskPlan(
    val qty: Int,
    val lots: Int,
    val riskAmount: Double,
    val target: Double,
    val rewardAmount: Double,
    val capitalUsed: Double,
    val warnings: List<String>,
)

object Analysis {
    fun ema(v: List<Double>, n: Int): List<Double> {
        val k = 2.0 / (n + 1)
        val out = ArrayList<Double>(v.size)
        var e = v.first()
        for (x in v) {
            e = x * k + e * (1 - k)
            out.add(e)
        }
        return out
    }

    fun rsi(c: List<Double>, n: Int = 14): Double? {
        if (c.size <= n) return null
        var gain = 0.0
        var loss = 0.0
        for (i in c.size - n until c.size) {
            val d = c[i] - c[i - 1]
            if (d >= 0) gain += d else loss += abs(d)
        }
        if (loss == 0.0) return 100.0
        val rs = gain / loss
        return 100 - 100 / (1 + rs)
    }

    fun vwap(c: List<Candle>): Double? {
        var pv = 0.0
        var vol = 0.0
        for (x in c) {
            pv += (x.h + x.l + x.c) / 3 * x.v
            vol += x.v
        }
        return if (vol > 0) pv / vol else null // indices have no volume
    }

    fun minutesLeftInSession(): Int {
        val now = ZonedDateTime.now(IST)
        val mins = now.hour * 60 + now.minute
        return (15 * 60 + 30 - mins).coerceIn(5, 375)
    }

    fun analyze(c: List<Candle>): Tech? {
        if (c.size < 22) return null
        val closes = c.map { it.c }
        val last = closes.last()
        val e9 = ema(closes, 9).last()
        val e21 = ema(closes, 21).last()
        val vw = vwap(c)
        val rsi = rsi(closes)
        val dayHigh = c.maxOf { it.h }
        val dayLow = c.minOf { it.l }
        val orb = if (c.size > 15) c.take(15) else null
        val orbHigh = orb?.maxOf { it.h }
        val orbLow = orb?.minOf { it.l }
        val atr = c.takeLast(14).map { it.h - it.l }.average()
        val rets = closes.takeLast(61).zipWithNext { a, b -> ln(b / a) }
        val mean = rets.average()
        val sigma = sqrt(rets.map { (it - mean) * (it - mean) }.average())

        var score = 0
        val reasons = mutableListOf<String>()
        val cautions = mutableListOf<String>()

        if (vw != null) {
            if (last > vw) { score += 25; reasons += "Price is above VWAP (buyers in control today)" }
            else { score -= 25; reasons += "Price is below VWAP (sellers in control today)" }
        }
        if (e9 > e21) { score += 25; reasons += "EMA 9 above EMA 21 (short-term uptrend)" }
        else { score -= 25; reasons += "EMA 9 below EMA 21 (short-term downtrend)" }

        if (rsi != null) {
            when {
                rsi > 75 -> { score -= 15; reasons += "RSI %.0f overbought, chasing is risky".format(rsi) }
                rsi < 25 -> { score += 15; reasons += "RSI %.0f oversold, selling is risky".format(rsi) }
                rsi > 55 -> { score += 10; reasons += "RSI %.0f shows bullish momentum".format(rsi) }
                rsi < 45 -> { score -= 10; reasons += "RSI %.0f shows bearish momentum".format(rsi) }
                else -> reasons += "RSI %.0f is neutral".format(rsi)
            }
        }
        if (orbHigh != null && orbLow != null) {
            when {
                last > orbHigh -> { score += 25; reasons += "Broke above the first-15-minute high (opening range breakout)" }
                last < orbLow -> { score -= 25; reasons += "Broke below the first-15-minute low (opening range breakdown)" }
                else -> reasons += "Still inside the opening range, no breakout yet"
            }
        }
        val mom = (last / closes[closes.size - 6] - 1) * 100
        score += (mom * 30).toInt().coerceIn(-15, 15)
        reasons += "Last 5 minutes moved %+.2f%%".format(mom)
        score = score.coerceIn(-100, 100)

        val now = ZonedDateTime.now(IST)
        val m = now.hour * 60 + now.minute
        if (m < 9 * 60 + 30) cautions += "First 15 minutes after the open are very volatile"
        if (m > 15 * 60) cautions += "Close to market close: avoid fresh positions and square off intraday trades"
        if (atr / last < 0.0004) cautions += "Range is very tight right now, so there is little edge"
        if (vw == null) cautions += "No volume for indices, so VWAP is unavailable"

        val signal = when {
            score >= 35 -> "LONG BIAS"
            score <= -35 -> "SHORT BIAS"
            else -> "WAIT"
        }
        return Tech(last, vw, e9, e21, rsi, dayHigh, dayLow, orbHigh, orbLow, atr, sigma, signal, score, reasons, cautions)
    }

    /** Position sizing from risk % of capital. lot = 1 for equity. */
    fun plan(capital: Double, riskPct: Double, entry: Double, stop: Double, rr: Double, long: Boolean, lot: Int = 1): RiskPlan {
        val perUnit = abs(entry - stop)
        val riskAmt = capital * riskPct / 100
        val warnings = mutableListOf<String>()
        if (perUnit <= 0.0) {
            return RiskPlan(0, 0, riskAmt, entry, 0.0, 0.0, listOf("Entry and stop-loss cannot be the same"))
        }
        val rawQty = floor(riskAmt / perUnit).toInt()
        val lots = if (lot > 1) rawQty / lot else rawQty
        val qty = if (lot > 1) lots * lot else rawQty
        val target = if (long) entry + perUnit * rr else entry - perUnit * rr
        val used = qty * entry
        if (qty == 0) warnings += "Stop is too wide for your risk limit. Tighten the stop or reduce the size of your risk."
        if (long && stop >= entry) warnings += "For a long trade the stop-loss must be below the entry"
        if (!long && stop <= entry) warnings += "For a short trade the stop-loss must be above the entry"
        if (used > capital) warnings += "Position value is higher than your capital, so it needs margin/leverage"
        if (riskPct > 2.0) warnings += "Risking more than 2% per trade is aggressive"
        if (rr < 1.5) warnings += "Reward:risk below 1.5 needs a high win rate to be profitable"
        return RiskPlan(qty, lots, qty * perUnit, target, qty * perUnit * rr, used, warnings)
    }

    /** Monte Carlo on 1-minute random walk. Illustrative only: real markets are not a random walk. */
    fun simulate(entry: Double, stop: Double, target: Double, sigma: Double, minutes: Int, long: Boolean, runs: Int = 3000): Sim {
        val rnd = java.util.Random()
        val risk = abs(entry - stop).coerceAtLeast(1e-9)
        var hitT = 0
        var hitS = 0
        var sumR = 0.0
        val drift = -0.5 * sigma * sigma
        repeat(runs) {
            var p = entry
            var result = 0 // 1 target, -1 stop
            var m = 0
            while (m < minutes) {
                p *= exp(drift + sigma * rnd.nextGaussian())
                m++
                if (long) {
                    if (p <= stop) { result = -1; break }
                    if (p >= target) { result = 1; break }
                } else {
                    if (p >= stop) { result = -1; break }
                    if (p <= target) { result = 1; break }
                }
            }
            when (result) {
                1 -> { hitT++; sumR += abs(target - entry) / risk }
                -1 -> { hitS++; sumR -= 1.0 }
                else -> sumR += (if (long) p - entry else entry - p) / risk
            }
        }
        val n = runs.toDouble()
        return Sim(hitT / n, hitS / n, (runs - hitT - hitS) / n, sumR / n)
    }

    fun scenarioMoves(): List<Double> = listOf(-2.0, -1.0, -0.5, 0.0, 0.5, 1.0, 2.0)

    fun roundTo(v: Double, step: Double): Double = (v / step).let { Math.round(it) * step }

    fun clampPrice(p: Double) = max(0.05, min(p, 1e9))
}
