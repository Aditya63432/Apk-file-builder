package com.marketmind.ai

import java.time.Instant
import java.time.LocalDate
import kotlin.math.abs

data class Backtest(
    val trades: Int,
    val wins: Int,
    val totalPct: Double,   // compounded return of the crossover rule, before costs
    val buyHoldPct: Double, // simple buy-and-hold over the same period
    val bars: Int,
)

data class CrossResult(
    val inst: Instrument,
    val close: Double,
    val fast: Double,
    val slow: Double,
    val bullish: Boolean,      // fast SMA is above slow SMA now
    val barsSince: Int,        // trading days since the last crossover (0 = on the latest bar)
    val crossDate: String,     // date of the last crossover
    val gapPct: Double,        // distance between the two averages as % of price
    val fresh: Boolean,
    val signal: String,        // FRESH BUY / FRESH SELL / UPTREND / DOWNTREND
    val backtest: Backtest?,
)

/**
 * Simple moving-average crossover screener on daily candles (the idea from the Zerodha Varsity
 * "first algo" video: a fast SMA crossing a slow SMA). It only produces signals. It never places orders.
 */
object Screener {
    fun sma(v: List<Double>, n: Int): List<Double?> {
        val out = ArrayList<Double?>(v.size)
        var sum = 0.0
        for (i in v.indices) {
            sum += v[i]
            if (i >= n) sum -= v[i - n]
            out.add(if (i >= n - 1) sum / n else null)
        }
        return out
    }

    private fun dateOf(t: Long): String =
        if (t <= 0) "" else Instant.ofEpochMilli(t).atZone(IST).toLocalDate().toString()

    /** [candles] oldest first. Returns null if there is not enough history. */
    fun analyze(inst: Instrument, candles: List<Candle>, fastN: Int, slowN: Int, freshDays: Int): CrossResult? {
        if (fastN < 2 || slowN <= fastN || candles.size < slowN + 3) return null
        val closes = candles.map { it.c }
        val f = sma(closes, fastN)
        val s = sma(closes, slowN)
        val last = closes.lastIndex
        val fl = f[last] ?: return null
        val sl = s[last] ?: return null
        val bullish = fl > sl

        // walk back to the most recent bar where the fast SMA crossed the slow SMA
        var crossIdx = -1
        for (i in last downTo slowN) {
            val d = (f[i] ?: continue) - (s[i] ?: continue)
            val p = (f[i - 1] ?: continue) - (s[i - 1] ?: continue)
            if ((p <= 0 && d > 0) || (p >= 0 && d < 0)) {
                crossIdx = i
                break
            }
        }
        val barsSince = if (crossIdx < 0) last - (slowN - 1) else last - crossIdx
        val fresh = crossIdx >= 0 && barsSince <= freshDays
        val signal = when {
            fresh && bullish -> "FRESH BUY"
            fresh && !bullish -> "FRESH SELL"
            bullish -> "UPTREND"
            else -> "DOWNTREND"
        }
        return CrossResult(
            inst, closes[last], fl, sl, bullish, barsSince,
            if (crossIdx >= 0) dateOf(candles[crossIdx].t) else "",
            abs(fl - sl) / closes[last] * 100, fresh, signal,
            backtest(closes, f, s, slowN),
        )
    }

    /** Long-only: buy when the fast SMA crosses above the slow, sell when it crosses below. Ignores costs and slippage. */
    fun backtest(closes: List<Double>, f: List<Double?>, s: List<Double?>, slowN: Int): Backtest? {
        if (closes.size < slowN + 10) return null
        var entry = 0.0
        var inPos = false
        var trades = 0
        var wins = 0
        var equity = 1.0
        for (i in slowN until closes.size) {
            val d = (f[i] ?: continue) - (s[i] ?: continue)
            val p = (f[i - 1] ?: continue) - (s[i - 1] ?: continue)
            if (!inPos && p <= 0 && d > 0) {
                inPos = true
                entry = closes[i]
            } else if (inPos && p >= 0 && d < 0) {
                val ret = closes[i] / entry - 1
                equity *= 1 + ret
                trades++
                if (ret > 0) wins++
                inPos = false
            }
        }
        if (inPos) { // count the open trade at the latest close
            val ret = closes.last() / entry - 1
            equity *= 1 + ret
            trades++
            if (ret > 0) wins++
        }
        val start = closes[slowN - 1]
        return Backtest(trades, wins, (equity - 1) * 100, (closes.last() / start - 1) * 100, closes.size - slowN)
    }

    /**
     * Screens a list of instruments. [fetch] returns daily candles, oldest first.
     * The still-forming candle for today is dropped unless [includeToday] is true.
     */
    suspend fun screen(
        instruments: List<Instrument>,
        fastN: Int,
        slowN: Int,
        freshDays: Int,
        includeToday: Boolean,
        fetch: suspend (Instrument) -> List<Candle>?,
    ): List<CrossResult> {
        val out = ArrayList<CrossResult>()
        val today = LocalDate.now(IST)
        for (inst in instruments) {
            var c = fetch(inst) ?: continue
            if (!includeToday && c.isNotEmpty()) {
                val lastDate = Instant.ofEpochMilli(c.last().t).atZone(IST).toLocalDate()
                if (c.last().t > 0 && !lastDate.isBefore(today)) c = c.dropLast(1)
            }
            analyze(inst, c, fastN, slowN, freshDays)?.let { out.add(it) }
        }
        return out.sortedWith(compareBy<CrossResult>({ !it.fresh }, { it.barsSince }, { -it.gapPct }))
    }
}
