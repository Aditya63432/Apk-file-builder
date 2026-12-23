package com.marketmind.ai

import kotlin.math.abs

data class RegimeRead(val name: String, val explain: String, val bias: Int, val at: Long)

/** One plain label for the whole market, with the reasons behind it. */
object MarketRegime {
    fun read(scan: List<ScanItem>, vix: Quote?, morning: Morning?, nowMs: Long): RegimeRead {
        val idx = scan.filter { it.inst.isIndex && it.setup?.blocks?.none { b -> b.startsWith("Chart") || b.startsWith("No live") } != false }
        if (idx.isEmpty()) return RegimeRead("Not enough data", "Waiting for fresh index prices.", 0, nowMs)
        val tr = idx.map { ScoreEngine.trend(it.tech) }.average()
        val stocks = scan.filter { !it.inst.isIndex }
        val up = stocks.count { ScoreEngine.trend(it.tech) > 0.3 }
        val down = stocks.count { ScoreEngine.trend(it.tech) < -0.3 }
        val above = idx.count { i -> i.tech.orbHigh?.let { i.tech.last > it } == true }
        val below = idx.count { i -> i.tech.orbLow?.let { i.tech.last < it } == true }
        val choppy = idx.count { it.tech.pro.regime.trend.startsWith("Sideways") } * 2 > idx.size
        val hot = idx.count { it.tech.pro.regime.volatility == "High" } * 2 > idx.size
        val vixUp = vix?.changePct() ?: 0.0
        val stretched = idx.count { i -> i.tech.rsi?.let { (tr > 0 && it > 75) || (tr < 0 && it < 25) } == true } * 2 > idx.size
        val turning = idx.count { (it.tech.pro.t5 * it.tech.pro.t15) < 0 } * 2 > idx.size

        val name = when {
            (vix != null && vix.ltp > 22) || vixUp > 8 || (hot && choppy) -> "High volatility"
            (stretched || (abs(tr) < 0.6 && turning)) && !choppy -> "Potential reversal"
            above * 2 > idx.size && tr > 0.4 && !choppy -> "Breakout"
            below * 2 > idx.size && tr < -0.4 && !choppy -> "Breakout"
            tr >= 0.4 && !choppy -> "Bullish"
            tr <= -0.4 && !choppy -> "Bearish"
            else -> "Sideways"
        }
        val bias = if (tr >= 0.4) 1 else if (tr <= -0.4) -1 else 0
        val parts = ArrayList<String>()
        parts += when (bias) { 1 -> "The index trend is up"; -1 -> "The index trend is down"; else -> "The indices have no clear trend" } + if (choppy) " but price is choppy." else "."
        if (name == "Breakout") parts += "Most indices are ${if (tr > 0) "above" else "below"} their first 15-minute range."
        if (stretched) parts += "The move looks stretched."
        if (turning && name == "Potential reversal") parts += "The 5-minute and 15-minute trends disagree."
        if (stocks.isNotEmpty()) parts += "$up of ${stocks.size} watchlist stocks are rising and $down are falling."
        parts += if (vix == null) "India VIX is not available." else "India VIX is %.1f (%+.1f%%).".format(vix.ltp, vixUp)
        parts += if (morning == null) "World market data is not available." else morning.headline
        return RegimeRead(name, parts.joinToString(" "), bias, nowMs)
    }
}
