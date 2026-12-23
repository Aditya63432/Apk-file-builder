package com.marketmind.ai

import kotlin.math.abs

data class ChainRead(
    val expiry: String, val spot: Double, val pcr: Double,
    val maxPain: Double?, val callWall: Double?, val putFloor: Double?,
    val bias: String, val notes: List<String>,
    val pcrChange: Double? = null, // against the previous session
    val oiFlow: Double? = null,    // -1 (all new call writing) to +1 (all new put writing)
    val atmIv: Double? = null, val ivChange: Double? = null, // volatility points, change since first seen today
    val at: Long = 0L,
)

/** Reads an option chain: put-call ratio, max pain and the strikes with the most open interest. These are context, not signals. */
object OptionsAnalytics {
    private val firstIv = java.util.concurrent.ConcurrentHashMap<String, Double>()

    /** Works out volatility and delta from the live premium wherever the provider left them empty. */
    fun withGreeks(ch: OptChain, today: java.time.LocalDate): OptChain {
        val exp = try { java.time.LocalDate.parse(ch.expiry.take(10)) } catch (e: Exception) { return ch }
        val t = maxOf(java.time.temporal.ChronoUnit.DAYS.between(today, exp).toDouble(), 0.3) / 365.0
        if (ch.spot <= 0) return ch
        fun fill(call: Boolean, k: Double, prem: Double, iv: Double, delta: Double): Pair<Double, Double> {
            if (iv > 0 && delta != 0.0) return iv to delta
            val v = Options.impliedVol(call, ch.spot, k, t, prem) ?: return iv to delta
            return v * 100 to Options.bs(call, ch.spot, k, t, v).delta
        }
        return ch.copy(strikes = ch.strikes.map { s ->
            val (ci, cd) = fill(true, s.strike, s.callLtp, s.callIv, s.callDelta)
            val (pi, pd) = fill(false, s.strike, s.putLtp, s.putIv, s.putDelta)
            s.copy(callIv = ci, callDelta = cd, putIv = pi, putDelta = pd)
        })
    }

    fun read(ch: OptChain, under: String = ""): ChainRead? {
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
        // ---- what changed ----
        val chC = s.sumOf { it.callOiCh }
        val chP = s.sumOf { it.putOiCh }
        val hasChange = s.any { it.callOiCh != 0.0 || it.putOiCh != 0.0 }
        val prevC = totC - chC
        val pcrChange = if (hasChange && prevC > 0 && totC > 0) pcr - (totP - chP) / prevC else null
        val moved = s.sumOf { abs(it.callOiCh) + abs(it.putOiCh) }
        val oiFlow = if (hasChange && moved > 0) (chP - chC) / moved else null
        val atm = s.minByOrNull { abs(it.strike - ch.spot) }
        val atmIv = atm?.let { a -> listOf(a.callIv, a.putIv).filter { it > 0 }.takeIf { it.isNotEmpty() }?.average() }
        val key = "$under|${java.time.LocalDate.now(IST)}|${ch.expiry}"
        val ivChange = if (atmIv == null || under.isBlank()) null else atmIv - (firstIv.putIfAbsent(key, atmIv) ?: atmIv)
        if (!hasChange) notes += "Change in open interest is not available right now."
        else {
            notes += "New positions today: calls %+,.0f, puts %+,.0f.".format(chC, chP)
            s.maxByOrNull { it.callOiCh }?.takeIf { it.callOiCh > 0 }?.let { notes += "Most new call positions at %,.0f.".format(it.strike) }
            s.maxByOrNull { it.putOiCh }?.takeIf { it.putOiCh > 0 }?.let { notes += "Most new put positions at %,.0f.".format(it.strike) }
        }
        atmIv?.let { v -> notes += "At-the-money volatility %.1f%%".format(v) + (ivChange?.takeIf { abs(it) >= 0.1 }?.let { ", %+.1f since first read today.".format(it) } ?: ".") }
        return ChainRead(ch.expiry, ch.spot, pcr, maxPain, callWall, putFloor, bias, notes, pcrChange, oiFlow, atmIv, ivChange, at = ch.at)
    }
}

data class Perf(
    val trades: Int, val winRate: Double, val avgWin: Double, val avgLoss: Double,
    val profitFactor: Double?, val expectancy: Double, val netPnl: Double, val maxDrawdown: Double,
    val bestLabel: String?,
)

private class ClosedRow(val pnl: Double, val grade: String, val closedAt: Long)

/** Statistics from finished paper trades. A trade closed in two halves counts once, and a trade still half open is left out. */
object PerfStats {
    fun of(list: List<PaperTrade>, openIds: Set<Long> = emptySet()): Perf? {
        val t = list.filter { it.posId !in openIds }.groupBy { it.account to it.posId }.values
            .map { p -> ClosedRow(p.sumOf { it.pnl }, p.first().grade, p.maxOf { it.closedAt }) }.sortedBy { it.closedAt }
        if (t.isEmpty()) return null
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
