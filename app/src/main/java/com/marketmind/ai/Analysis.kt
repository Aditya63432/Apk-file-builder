package com.marketmind.ai

import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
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
        val pro = Indicators.pro(c)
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
        if (e9 > e21) { score += 20; reasons += "EMA 9 above EMA 21 (short-term uptrend)" }
        else { score -= 20; reasons += "EMA 9 below EMA 21 (short-term downtrend)" }

        if (pro.t5 != 0) {
            score += 10 * pro.t5
            reasons += if (pro.t5 > 0) "5-minute trend is up" else "5-minute trend is down"
        }
        if (pro.t15 != 0) {
            score += 10 * pro.t15
            reasons += if (pro.t15 > 0) "15-minute trend is up" else "15-minute trend is down"
        }
        pro.supertrendUp?.let {
            score += if (it) 10 else -10
            reasons += if (it) "Supertrend (5m) is bullish" else "Supertrend (5m) is bearish"
        }
        pro.macdHist?.let {
            score += if (it > 0) 5 else -5
            reasons += if (it > 0) "MACD histogram positive (momentum rising)" else "MACD histogram negative (momentum falling)"
        }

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
                last > orbHigh -> { score += 20; reasons += "Above the first-15-minute high (opening range breakout)" }
                last < orbLow -> { score -= 20; reasons += "Below the first-15-minute low (opening range breakdown)" }
                else -> reasons += "Still inside the opening range, no breakout yet"
            }
        }
        val mom = (last / closes[closes.size - 6] - 1) * 100
        score += (mom * 30).toInt().coerceIn(-15, 15)
        reasons += "Last 5 minutes moved %+.2f%%".format(mom)
        score = score.coerceIn(-100, 100)

        val now = ZonedDateTime.now(IST)
        val ses = Indicators.session(now)
        if (ses.quality == 0) cautions += "${ses.label}: ${ses.advice}"
        if (ses.label == "Midday chop") cautions += ses.advice
        if (atr / last < 0.0004) cautions += "Range is very tight right now, so there is little edge"
        if (pro.regime.trend.startsWith("Sideways")) cautions += "Market is choppy: trend signals fail more often here"
        if (pro.regime.volatility == "High") cautions += "Volatility is high: widen stops or cut size"
        if (vw == null) cautions += "No volume for indices, so VWAP is unavailable"

        val signal = when {
            score >= 35 -> "LONG BIAS"
            score <= -35 -> "SHORT BIAS"
            else -> "WAIT"
        }
        val vols = c.map { it.v }
        val volRatio = if (vols.size >= 12 && vols.takeLast(11).dropLast(1).average() > 0.0)
            vols.takeLast(2).dropLast(1).first() / vols.takeLast(12).dropLast(2).average() else null
        return Tech(last, vw, e9, e21, rsi, dayHigh, dayLow, orbHigh, orbLow, atr, sigma, signal, score, reasons, cautions, pro, volRatio)
    }

    // ------------------------------------------------------------------
    // Trade plan + checklist
    // ------------------------------------------------------------------
    fun buildPlan(tech: Tech, c: List<Candle>, entry: Double, long: Boolean, rr: Double, pv: Pivots?): TradePlan {
        val atr = tech.atr
        val recent = c.takeLast(10)
        val structure = if (long) recent.minOf { it.l } - 0.1 * atr else recent.maxOf { it.h } + 0.1 * atr
        val dist = abs(entry - structure).coerceIn(2.5 * atr, 8.0 * atr)
        val stop = if (long) entry - dist else entry + dist
        val t1 = if (long) entry + dist else entry - dist
        val t2 = if (long) entry + dist * rr else entry - dist * rr
        val levels = listOfNotNull(
            pv?.pp, pv?.r1, pv?.r2, pv?.r3, pv?.s1, pv?.s2, pv?.s3, pv?.prevHigh, pv?.prevLow, pv?.prevClose,
            tech.dayHigh, tech.dayLow, tech.vwap,
        )
        val next = if (long) levels.filter { it > entry * 1.0002 }.minOrNull() else levels.filter { it < entry * 0.9998 }.maxOrNull()
        val room = next?.let { abs(it - entry) / dist }
        return TradePlan(
            long = long, entry = entry, stop = stop, t1 = t1, t2 = t2, riskPerUnit = dist,
            nextLevel = next, roomR = room,
            stopWhy = "Beyond the last 10-candle ${if (long) "low" else "high"}, at least 2.5x the typical 1-minute range",
            trail = "At +1R move the stop to your entry and book half. After that trail it behind the 1-minute EMA 21 or the last swing ${if (long) "low" else "high"}.",
        )
    }

    fun checklist(tech: Tech, plan: TradePlan, qty: Int, ses: Session, disc: Discipline): List<CheckItem> {
        val dir = if (plan.long) 1 else -1
        val p = tech.pro
        val out = ArrayList<CheckItem>()
        out += CheckItem(
            "Higher timeframes agree",
            p.t5 != -dir && p.t15 != -dir && (p.t5 == dir || p.t15 == dir),
            "5m ${arrow(p.t5)}  15m ${arrow(p.t15)}",
        )
        out += CheckItem(
            "Price on the right side of VWAP",
            tech.vwap?.let { if (plan.long) tech.last > it else tech.last < it } ?: false,
            tech.vwap?.let { "VWAP %.2f".format(it) } ?: "Not available for indices, so it earns nothing",
            tech.vwap != null,
        )
        out += CheckItem(
            "Supertrend agrees",
            p.supertrendUp?.let { it == plan.long } ?: false,
            when (p.supertrendUp) { true -> "Bullish"; false -> "Bearish"; null -> "Not enough data" },
            p.supertrendUp != null,
        )
        val trending = (plan.long && p.regime.trend == "Trending up") || (!plan.long && p.regime.trend == "Trending down")
        out += CheckItem("Market is trending your way", trending, p.regime.trend)
        out += CheckItem(
            "Room to the next level (1.5R or more)",
            plan.roomR == null || plan.roomR >= 1.5,
            plan.roomR?.let { "%.1fR to %.2f".format(it, plan.nextLevel) } ?: "No nearby level found",
        )
        out += CheckItem("Good time of day", ses.quality >= 1, ses.label)
        out += CheckItem("Size fits your risk rule", qty > 0, if (qty > 0) "$qty units" else "Stop too wide for your risk limit")
        out += CheckItem("Within your daily rules", !disc.blocked, disc.reason ?: "Trades ${disc.tradesToday}/${disc.maxTrades}, loss streak ${disc.lossStreak}")
        out += CheckItem(
            "Volume backs the move",
            tech.volRatio?.let { it >= 0.8 } ?: false,
            tech.volRatio?.let { "Last candle volume %.1fx recent average".format(it) } ?: "Not available for indices, so it earns nothing",
            tech.volRatio != null,
        )
        out += CheckItem(
            "Not overbought or oversold against you",
            tech.rsi?.let { if (plan.long) it < 75 else it > 25 } ?: false,
            tech.rsi?.let { "RSI %.0f".format(it) } ?: "Not enough data",
            tech.rsi != null,
        )
        val risk = Events.nearRisk(java.time.LocalDate.now(IST))
        out += CheckItem("No major scheduled event", risk.isEmpty(), risk.firstOrNull()?.let { "${it.title} (${it.date})" } ?: "Nothing big today or tomorrow")
        return out
    }

    fun arrow(t: Int) = when {
        t > 0 -> "up"
        t < 0 -> "down"
        else -> "flat"
    }

    fun grade(items: List<CheckItem>): Pair<String, String> {
        val ok = items.count { it.ok && it.known }
        return when {
            ok >= 9 -> "A" to "Strong setup: most conditions line up."
            ok >= 7 -> "B" to "Decent setup: be selective and keep size modest."
            else -> "C" to "Weak setup: most conditions are missing. Skipping is a valid trade."
        }
    }

    // ------------------------------------------------------------------
    // Position sizing and simulation
    // ------------------------------------------------------------------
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
        if (qty == 0) warnings += "Stop is too wide for your risk limit. Tighten the stop or accept a smaller risk."
        if (long && stop >= entry) warnings += "For a long trade the stop-loss must be below the entry"
        if (!long && stop <= entry) warnings += "For a short trade the stop-loss must be above the entry"
        if (used > capital) warnings += "Position value is higher than your capital, so it needs margin/leverage"
        if (riskPct > 2.0) warnings += "Risking more than 2% per trade is aggressive"
        if (rr < 1.5) warnings += "Reward:risk below 1.5 needs a high win rate to be profitable"
        return RiskPlan(qty, lots, qty * perUnit, target, qty * perUnit * rr, used, warnings)
    }

    /** Monte Carlo on a 1-minute random walk. Illustrative only: real markets are not a random walk. */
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

    /** Discipline status from today's journal and your rules. Advisory only. */
    fun discipline(journal: List<JournalEntry>, s: Settings): Discipline {
        val today = java.time.LocalDate.now(IST)
        val list = journal
            .filter { java.time.Instant.ofEpochMilli(it.time).atZone(IST).toLocalDate() == today }
            .sortedByDescending { it.time }
        var streak = 0
        for (t in list) {
            if (t.pnl < 0) streak++ else break
        }
        val pnl = list.sumOf { it.pnl }
        val limit = s.capital * s.dailyLossPct / 100
        val reason = when {
            pnl <= -limit -> "Daily loss limit reached. Stop trading for today."
            streak >= s.maxLosses -> "$streak losses in a row. Take a break before the next trade."
            list.size >= s.maxTrades -> "You have taken ${list.size} trades today (your max is ${s.maxTrades})."
            else -> null
        }
        return Discipline(list.size, s.maxTrades, streak, s.maxLosses, pnl, limit, reason != null, reason)
    }

    fun scenarioMoves(): List<Double> = listOf(-2.0, -1.0, -0.5, 0.0, 0.5, 1.0, 2.0)
}
