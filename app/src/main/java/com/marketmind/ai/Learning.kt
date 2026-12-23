package com.marketmind.ai

import java.time.Instant
import kotlin.math.abs

/** One finished paper trade. The two halves of a trade are joined. */
data class ClosedTrade(
    val posId: Long, val account: String, val symbol: String, val kind: String, val strategy: String, val regime: String, val total: Int,
    val version: Int, val openedAt: Long, val closedAt: Long, val pnl: Double, val risk: Double, val rr: Double, val reason: String,
) {
    val r: Double? get() = if (risk > 0) pnl / risk else null
}

data class Stat(
    val name: String, val trades: Int, val winRate: Double, val avgWin: Double, val avgLoss: Double, val profitFactor: Double?,
    val expectancy: Double, val avgR: Double?, val maxDrawdown: Double, val net: Double, val winStreak: Int, val lossStreak: Int,
)

data class StrategyVersion(val id: Long, val version: Int, val what: String)

data class Proposal(val strategy: String, val text: String)

object Learning {
    const val MIN_TRADES = 30
    const val MIN_CHECK = 10

    fun closed(trades: List<PaperTrade>, openIds: Set<Long>): List<ClosedTrade> =
        trades.filter { it.posId !in openIds }.groupBy { it.account to it.posId }.values.map { p ->
            val last = p.maxByOrNull { it.closedAt }!!
            ClosedTrade(last.posId, last.account, last.symbol, last.kind, last.strategy.ifBlank { "Before scoring" }, last.regime.ifBlank { "Not recorded" },
                last.total, last.version, last.openedAt, last.closedAt, p.sumOf { it.pnl }, last.risk, last.rr, last.reason)
        }.sortedBy { it.closedAt }

    fun stat(name: String, list: List<ClosedTrade>): Stat {
        val l = list.sortedBy { it.closedAt }
        val w = l.filter { it.pnl > 0 }
        val x = l.filter { it.pnl <= 0 }
        val gw = w.sumOf { it.pnl }; val gl = abs(x.sumOf { it.pnl })
        var cum = 0.0; var peak = 0.0; var dd = 0.0
        var ws = 0; var ls = 0; var mw = 0; var ml = 0
        for (t in l) {
            cum += t.pnl; peak = maxOf(peak, cum); dd = maxOf(dd, peak - cum)
            if (t.pnl > 0) { ws++; ls = 0 } else { ls++; ws = 0 }
            mw = maxOf(mw, ws); ml = maxOf(ml, ls)
        }
        val rs = l.mapNotNull { it.r }
        return Stat(name, l.size, if (l.isEmpty()) 0.0 else w.size * 100.0 / l.size, if (w.isEmpty()) 0.0 else gw / w.size, if (x.isEmpty()) 0.0 else gl / x.size,
            if (gl > 0) gw / gl else null, if (l.isEmpty()) 0.0 else l.sumOf { it.pnl } / l.size, if (rs.isEmpty()) null else rs.average(), dd, l.sumOf { it.pnl }, mw, ml)
    }

    fun scoreRange(total: Int) = when { total <= 0 -> "Before scoring"; total >= 90 -> "90 to 100"; total >= 80 -> "80 to 89"; total >= 70 -> "70 to 79"; total >= 60 -> "60 to 69"; else -> "Below 60" }

    private fun hour(ms: Long) = Instant.ofEpochMilli(ms).atZone(IST).let { val m = it.hour * 60 + it.minute
        when { m < 11 * 60 + 30 -> "9:30 to 11:30"; m < 13 * 60 + 30 -> "11:30 to 13:30"; else -> "13:30 to 15:00" } }

    val groupings: List<Pair<String, (ClosedTrade) -> String>> = listOf(
        "Strategy" to { t -> t.strategy },
        "Score" to { t -> scoreRange(t.total) },
        "Market" to { t -> t.regime },
        "Time" to { t -> hour(t.openedAt) },
        "Instrument" to { t -> t.symbol },
        "Type" to { t -> when (t.kind) { "OPT" -> "Options"; "FUT" -> "Futures"; else -> "Stocks" } },
        "Exit" to { t -> if (t.reason.startsWith("Square-off")) "Square-off" else t.reason },
        "Reward to risk" to { t -> when { t.rr <= 0 -> "Not recorded"; t.rr < 1.5 -> "Below 1.5"; t.rr < 2 -> "1.5 to 2"; else -> "2 or more" } },
    )

    fun by(list: List<ClosedTrade>, key: (ClosedTrade) -> String): List<Stat> = list.groupBy(key).map { (k, v) -> stat(k, v) }.sortedByDescending { it.net }

    /** Did higher scores really do better? Uses results per unit of risk, so account size does not matter. */
    fun scoreTest(list: List<ClosedTrade>): Pair<List<Stat>, String> {
        val scored = list.filter { it.total > 0 }
        val groups = by(scored) { scoreRange(it.total) }.sortedBy { it.name }
        val hi = scored.filter { it.total >= 80 }.mapNotNull { it.r }
        val lo = scored.filter { it.total in 1..79 }.mapNotNull { it.r }
        val text = when {
            hi.size < MIN_TRADES || lo.size < MIN_TRADES -> "Not proven yet. It needs $MIN_TRADES finished trades scored 80 or more (now ${hi.size}) and $MIN_TRADES scored below 80 (now ${lo.size})."
            hi.average() > lo.average() + 0.1 -> "Higher scores did better so far: %+.2f against %+.2f times the risk per trade.".format(hi.average(), lo.average())
            else -> "The score is NOT working: trades at 80 or more made %+.2f times the risk, against %+.2f for lower scores.".format(hi.average(), lo.average())
        }
        return groups to text
    }

    /**
     * Suggests pausing a strategy only when it lost money in the first part of its trades AND again in later trades that
     * were not used to form the suggestion. Nothing changes until the user approves.
     */
    fun proposals(list: List<ClosedTrade>, st: Settings): List<Proposal> =
        list.filter { it.total > 0 && it.version == st.strategyVersion }.groupBy { it.strategy }.filterKeys { it !in st.pausedStrategies }.mapNotNull { (name, l0) ->
            val l = l0.sortedBy { it.closedAt }.filter { it.r != null }
            if (l.size < MIN_TRADES + MIN_CHECK) return@mapNotNull null
            val cut = maxOf(MIN_TRADES, l.size * 7 / 10)
            val first = l.take(cut).map { it.r!! }.average()
            val later = l.drop(cut).takeIf { it.size >= MIN_CHECK }?.map { it.r!! }?.average() ?: return@mapNotNull null
            if (first >= -0.05 || later >= -0.05) null
            else Proposal(name, "\"$name\" lost money in its first $cut trades (%+.2f times the risk each) and again in the next ${l.size - cut} (%+.2f). Pause it?".format(first, later))
        }
}
