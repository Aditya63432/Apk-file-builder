package com.marketmind.ai

import kotlin.math.abs

data class ChainRead(
    val expiry: String, val spot: Double, val pcr: Double,
    val maxPain: Double?, val callWall: Double?, val putFloor: Double?,
    val bias: String, val notes: List<String>,
)

/** Reads an option chain: put-call ratio, max pain and the strikes with the most open interest. These are context, not signals. */
object OptionsAnalytics {
    fun read(ch: OptChain): ChainRead? {
        val s = ch.strikes.filter { it.callOi > 0 || it.putOi > 0 }
        if (s.isEmpty()) return null
        val totC = s.sumOf { it.callOi }
        val totP = s.sumOf { it.putOi }
        val pcr = if (totC > 0) totP / totC else ch.pcr
        // Max pain: the expiry price where option buyers lose the most in total.
        val maxPain = s.minByOrNull { k ->
            s.sumOf { o -> maxOf(0.0, k.strike - o.strike) * o.callOi + maxOf(0.0, o.strike - k.strike) * o.putOi }
        }?.strike
        val callWall = s.filter { it.strike >= ch.spot }.maxByOrNull { it.callOi }?.strike
        val putFloor = s.filter { it.strike <= ch.spot }.maxByOrNull { it.putOi }?.strike
        val notes = ArrayList<String>()
        val bias = when {
            pcr >= 1.3 -> "Bullish lean (heavy put writing)"
            pcr >= 1.0 -> "Mildly bullish"
            pcr <= 0.7 -> "Bearish lean (heavy call writing)"
            pcr < 1.0 -> "Mildly bearish"
            else -> "Neutral"
        }
        notes += "Put-call ratio %.2f. Above 1.3 often means support is strong, below 0.7 means resistance is strong. Extreme readings can also reverse.".format(pcr)
        callWall?.let { notes += "Biggest call open interest at %,.0f: likely resistance.".format(it) }
        putFloor?.let { notes += "Biggest put open interest at %,.0f: likely support.".format(it) }
        maxPain?.let {
            val d = ch.spot - it
            notes += "Max pain %,.0f (spot is %,.0f points %s it). Price tends to drift toward it near expiry, not always.".format(it, abs(d), if (d >= 0) "above" else "below")
        }
        if (callWall != null && putFloor != null && callWall > putFloor)
            notes += "Likely range until expiry: %,.0f to %,.0f. A close outside it is a breakout signal.".format(putFloor, callWall)
        return ChainRead(ch.expiry, ch.spot, pcr, maxPain, callWall, putFloor, bias, notes)
    }
}

data class Perf(
    val trades: Int, val winRate: Double, val avgWin: Double, val avgLoss: Double,
    val profitFactor: Double?, val expectancy: Double, val netPnl: Double, val maxDrawdown: Double,
    val bestLabel: String?,
)

/** Honest statistics from the paper trades. Only full exits and half-exits count as separate rows. */
object PerfStats {
    fun of(list: List<PaperTrade>): Perf? {
        if (list.isEmpty()) return null
        val t = list.sortedBy { it.closedAt }
        val wins = t.filter { it.pnl > 0 }
        val losses = t.filter { it.pnl <= 0 }
        val gw = wins.sumOf { it.pnl }
        val gl = -losses.sumOf { it.pnl }
        var cum = 0.0; var peak = 0.0; var dd = 0.0
        for (x in t) { cum += x.pnl; if (cum > peak) peak = cum; dd = maxOf(dd, peak - cum) }
        val byGrade = t.groupBy { it.grade.ifBlank { "?" } }.mapValues { e -> e.value.sumOf { it.pnl } }
        return Perf(
            t.size, wins.size * 100.0 / t.size,
            if (wins.isEmpty()) 0.0 else gw / wins.size,
            if (losses.isEmpty()) 0.0 else gl / losses.size,
            if (gl > 0) gw / gl else null,
            t.sumOf { it.pnl } / t.size, t.sumOf { it.pnl }, dd,
            byGrade.maxByOrNull { it.value }?.let { "Grade ${it.key}" },
        )
    }
}
