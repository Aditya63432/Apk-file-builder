package com.marketmind.ai

import kotlin.math.abs
import kotlin.math.roundToInt

data class GroupScore(val name: String, val points: Int, val max: Int, val available: Boolean, val why: String)

/** [total] measures how many independent checks agree. It is not a chance of winning. */
data class SetupScore(
    val total: Int, val label: String, val bullish: Boolean, val groups: List<GroupScore>,
    val blocks: List<String>, val strategy: String, val at: Long,
) {
    val missing: List<String> get() = groups.filter { !it.available }.map { it.name }
}

enum class Buildup(val text: String, val bullish: Boolean) {
    LONG_BUILDUP("Long buildup", true), SHORT_COVERING("Short covering", true),
    SHORT_BUILDUP("Short buildup", false), LONG_UNWINDING("Long unwinding", false),
}

/** Everything one score is based on. A null means "we do not have it" and earns no points. */
class ScoreInput(
    val inst: Instrument, val long: Boolean, val tech: Tech, val candles: List<Candle>, val quote: Quote?, val nowMs: Long,
    val volumeCandles: List<Candle>? = null, // the instrument itself, or its future when it is an index
    val pastVolume: List<Candle>? = null,
    val pivots: Pivots? = null, val chain: ChainRead? = null, val futures: Buildup? = null,
    val vix: Quote? = null, val morning: Morning? = null, val news: List<NewsItem>? = null, val newsAt: Long = 0L,
    val eventRisk: String? = null, val sessionQuality: Int = 2, val demo: Boolean = false,
)

object ScoreEngine {
    const val QUOTE_MAX_AGE = 60_000L
    const val CANDLE_MAX_AGE = 5 * 60_000L
    const val CHAIN_MAX_AGE = 12 * 60_000L
    const val WORLD_MAX_AGE = 60 * 60_000L

    fun label(total: Int) = when {
        total >= 90 -> "Exceptional"
        total >= 80 -> "Strong"
        total >= 70 -> "Moderate"
        total >= 60 -> "Weak"
        else -> "No trade"
    }

    /** How the price and open interest moved together. Null when either barely moved. */
    fun buildup(pricePct: Double, oiPct: Double): Buildup? = when {
        abs(pricePct) < 0.05 || abs(oiPct) < 0.5 -> null
        pricePct > 0 && oiPct > 0 -> Buildup.LONG_BUILDUP
        pricePct > 0 -> Buildup.SHORT_COVERING
        oiPct > 0 -> Buildup.SHORT_BUILDUP
        else -> Buildup.LONG_UNWINDING
    }

    fun futuresBuildup(c: List<Candle>?): Buildup? {
        val w = c?.filter { it.oi > 0 } ?: return null
        if (w.size < 10) return null
        return buildup((w.last().c / w.first().o - 1) * 100, (w.last().oi / w.first().oi - 1) * 100)
    }

    /** One reading of the trend from -1 to +1. Related indicators are blended here so they are counted once. */
    fun trend(t: Tech): Double {
        val st = when (t.pro.supertrendUp) { true -> 1.0; false -> -1.0; null -> 0.0 }
        val ema = if (t.ema9 > t.ema21) 1.0 else -1.0
        return 0.35 * t.pro.t15 + 0.25 * t.pro.t5 + 0.25 * st + 0.15 * ema
    }

    /** Today's volume so far compared with the average at the same time on earlier days. Null without enough history. */
    fun relativeVolume(today: List<Candle>, past: List<Candle>?): Double? {
        if (past.isNullOrEmpty() || today.isEmpty()) return null
        fun minute(t: Long) = java.time.Instant.ofEpochMilli(t).atZone(IST).let { it.hour * 60 + it.minute }
        val cut = (minute(today.last().t) / 5) * 5 // only whole 5-minute blocks
        val days = past.groupBy { java.time.Instant.ofEpochMilli(it.t).atZone(IST).toLocalDate() }.values
            .map { d -> d.filter { minute(it.t) < cut }.sumOf { it.v } }.filter { it > 0 }
        val now = today.filter { minute(it.t) < cut }.sumOf { it.v }
        return if (days.size < 3 || now <= 0) null else now / days.average()
    }

    fun strategy(t: Tech, long: Boolean): String {
        val breakout = if (long) t.orbHigh != null && t.last > t.orbHigh else t.orbLow != null && t.last < t.orbLow
        val tr = trend(t) * (if (long) 1 else -1)
        val nearVwap = t.vwap != null && abs(t.last - t.vwap) <= 3 * t.atr
        return when {
            breakout && tr > 0 -> "Opening range breakout"
            tr >= 0.6 && nearVwap -> "Trend pullback"
            tr >= 0.6 -> "Trend continuation"
            tr <= 0 -> "Reversal"
            else -> "Mixed setup"
        }
    }

    fun score(x: ScoreInput): SetupScore {
        val dir = if (x.long) 1 else -1
        val side = if (x.long) "up" else "down"
        val t = x.tech
        val g = ArrayList<GroupScore>()

        // ---- trend 20 ----
        val c = trend(t) * dir
        val choppy = t.pro.regime.trend.startsWith("Sideways")
        val tp = (20 * c.coerceAtLeast(0.0) * (if (choppy) 0.6 else 1.0)).roundToInt()
        g += GroupScore("Market trend", tp, 20, true, (if (c >= 0.6) "The trend is clearly $side" else if (c > 0) "The trend is partly $side" else "The trend is against this trade") + if (choppy) ", but price is choppy" else "")

        // ---- price action 15 ----
        var pp = 0
        val pw = ArrayList<String>()
        val hi = t.orbHigh; val lo = t.orbLow
        if (hi != null && lo != null) {
            if (if (x.long) t.last > hi else t.last < lo) { pp += 6; pw += "broke the opening range" } else pw += "still inside the opening range"
        } else pw += "opening range not formed yet"
        val five = Indicators.resample(x.candles, 5)
        if (five.size >= 7) {
            val a = five.dropLast(1).takeLast(3); val b = five.dropLast(4).takeLast(3)
            val ok = if (x.long) a.maxOf { it.h } > b.maxOf { it.h } && a.minOf { it.l } > b.minOf { it.l }
            else a.maxOf { it.h } < b.maxOf { it.h } && a.minOf { it.l } < b.minOf { it.l }
            if (ok) { pp += 5; pw += if (x.long) "higher highs and lows" else "lower highs and lows" }
        }
        val pat = t.pro.patterns.firstOrNull { it.bullish != null }
        if (pat != null && pat.bullish == x.long) { pp += 4; pw += pat.name.substringBefore(':').lowercase() }
        g += GroupScore("Price action", pp, 15, true, pw.joinToString(", ").replaceFirstChar { it.uppercase() })

        // ---- volume 15 ----
        val vc = x.volumeCandles?.takeIf { v -> v.sumOf { it.v } > 0 && x.nowMs - v.last().t < CANDLE_MAX_AGE }
        if (vc == null) g += GroupScore("Volume", 0, 15, false, "No current volume data")
        else {
            var vp = 0
            val vw = ArrayList<String>()
            Analysis.vwap(vc)?.let { w ->
                if ((vc.last().c - w) * dir > 0) { vp += 6; vw += "price is on the right side of VWAP" } else vw += "price is on the wrong side of VWAP"
            }
            val rel = relativeVolume(vc, x.pastVolume)
            if (rel == null) vw += "no earlier days to compare volume with"
            else {
                vp += when { rel >= 1.5 -> 6; rel >= 1.1 -> 4; rel >= 0.8 -> 2; else -> 0 }
                vw += "volume is %.1fx normal for this time".format(rel)
            }
            val r = vc.takeLast(30)
            val with = r.filter { (it.c - it.o) * dir > 0 }.sumOf { it.v }; val all = r.sumOf { it.v }
            if (all > 0 && with / all >= 0.55) { vp += 3; vw += "most recent volume is on this side" }
            g += GroupScore("Volume", vp, 15, true, vw.joinToString(", ").replaceFirstChar { it.uppercase() })
        }

        // ---- options 15 ----
        val ch = x.chain?.takeIf { x.nowMs - it.at < CHAIN_MAX_AGE }
        if (ch == null) g += GroupScore("Options OI and PCR", 0, 15, false, "No current option data")
        else {
            var op = 0
            val ow = ArrayList<String>()
            if (if (x.long) ch.pcr >= 1.0 else ch.pcr < 1.0) op += 4
            ow += "put-call ratio %.2f".format(ch.pcr)
            ch.pcrChange?.let { if (it * dir > 0.02) { op += 3; ow += "moving in favour" } }
            ch.oiFlow?.let {
                if (it * dir >= 0.1) { op += 5; ow += if (x.long) "put writers are more active" else "call writers are more active" }
                else if (it * dir <= -0.1) ow += "option writers are positioned against it"
            }
            x.futures?.let { if (it.bullish == x.long) op += 3; ow += "futures: ${it.text.lowercase()}" }
            g += GroupScore("Options OI and PCR", op, 15, true, ow.joinToString(", ").replaceFirstChar { it.uppercase() })
        }

        // ---- support and resistance 10 ----
        val plan = Analysis.buildPlan(t, x.candles, x.quote?.ltp ?: t.last, x.long, 2.0, x.pivots)
        if (x.pivots == null) g += GroupScore("Support and resistance", 0, 10, false, "Yesterday's levels are not available")
        else {
            val wall = (if (x.long) ch?.callWall else ch?.putFloor)?.let { (it - plan.entry) * dir / plan.riskPerUnit }?.takeIf { it > 0 }
            val room = listOfNotNull(plan.roomR, wall).minOrNull()
            val rp = when { room == null -> 8; room >= 2 -> 10; room >= 1.5 -> 7; room >= 1 -> 3; else -> 0 }
            g += GroupScore("Support and resistance", rp, 10, true, room?.let { "Next barrier is %.1f times the risk away".format(it) } ?: "No barrier nearby")
        }

        // ---- India VIX 10 ----
        val vix = x.vix?.takeIf { x.nowMs - it.at < 10 * 60_000 }
        if (vix == null) g += GroupScore("India VIX", 0, 10, false, "India VIX is not available")
        else {
            var p = when { vix.ltp > 28 -> 0; vix.ltp > 22 -> 2; vix.ltp > 18 -> 4; vix.ltp >= 11 -> 6; else -> 4 }
            val chg = vix.changePct() ?: 0.0
            p += if (abs(chg) < 1.5) 2 else if (chg * dir < 0) 4 else 0
            g += GroupScore("India VIX", p, 10, true, "VIX %.1f (%+.1f%% today)".format(vix.ltp, chg))
        }

        // ---- global 10 ----
        val m = x.morning?.takeIf { x.nowMs - it.at < WORLD_MAX_AGE && GlobalCues.coverage(it.cues, x.nowMs) >= 3 }
        if (m == null) g += GroupScore("Global markets", 0, 10, false, "World market data is not available")
        else {
            val s = GlobalCues.score(m.cues, x.nowMs) * dir
            val p = when { s >= 3 -> 10; s == 2 -> 8; s == 1 -> 6; s == 0 -> 3; s == -1 -> 1; else -> 0 }
            g += GroupScore("Global markets", p, 10, true, if (s > 0) "World markets agree" else if (s == 0) "World markets are mixed" else "World markets point the other way")
        }

        // ---- news 5 ----
        val n = x.news?.takeIf { it.size >= 5 && x.nowMs - x.newsAt < WORLD_MAX_AGE }
        if (n == null) g += GroupScore("News", 0, 5, false, "Not enough recent headlines")
        else {
            val net = (n.count { it.tone == "Positive" } - n.count { it.tone == "Negative" }) * dir
            val p = if (x.eventRisk != null) 0 else if (net >= 3) 5 else if (net > -3) 3 else 0
            g += GroupScore("News", p, 5, true, x.eventRisk?.let { "Major event: $it" } ?: if (net >= 3) "Headlines agree" else if (net > -3) "Headlines are balanced" else "Headlines point the other way")
        }

        // ---- reasons no trade is allowed, whatever the score ----
        val blocks = ArrayList<String>()
        if (x.demo) blocks += "Demo prices, not the real market"
        if (x.quote == null || x.nowMs - x.quote.at > QUOTE_MAX_AGE) blocks += "No live price in the last 60 seconds"
        if (x.candles.isEmpty() || x.nowMs - x.candles.last().t > CANDLE_MAX_AGE) blocks += "Chart data is more than 5 minutes old"
        if (x.sessionQuality == 0) blocks += "Outside the trading window"

        val total = g.sumOf { it.points }
        return SetupScore(total, label(total), x.long, g, blocks, strategy(t, x.long), x.nowMs)
    }
}
