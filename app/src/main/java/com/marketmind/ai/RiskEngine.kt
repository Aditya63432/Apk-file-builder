package com.marketmind.ai

import java.time.Instant
import java.time.ZonedDateTime
import kotlin.math.floor
import kotlin.math.min

/** Estimated trading costs. Tax rates are the ones in force since 1 April 2026. */
object Costs {
    const val OPT_STT = 0.0015 // on the premium when selling
    const val FUT_STT = 0.0005 // on the contract value when selling
    private const val GST = 0.18

    /** Extra price given up per fill, as a fraction. */
    fun slip(kind: String) = if (kind == "OPT") PaperEngine.OPT_SLIP else PaperEngine.SLIP

    fun futures(entry: Double, exit: Double, q: Int, long: Boolean, share: Double): Double {
        val sell = (if (long) exit else entry) * q
        val turnover = (entry + exit) * q
        val brokerage = 20.0 * (1 + share)
        val exch = 0.00002 * turnover
        return brokerage + exch + FUT_STT * sell + 0.00002 * (turnover - sell) + GST * (brokerage + exch)
    }

    fun roundTrip(kind: String, entry: Double, exit: Double, q: Int, long: Boolean, share: Double = 1.0): Double = when (kind) {
        "OPT" -> PaperEngine.optCost(entry, exit, q, share)
        "FUT" -> futures(entry, exit, q, long, share)
        else -> PaperEngine.COST * entry * q
    }
}

data class RiskState(
    val blocked: String?, val dayPnl: Double, val openPnl: Double, val entriesToday: Int, val streak: Int,
    val openCount: Int, val equity: Double, val free: Double,
)

object RiskEngine {
    // Futures margin is an estimate. The exchange changes the real figure daily.
    const val INDEX_FUT_MARGIN = 0.15
    const val STOCK_FUT_MARGIN = 0.25

    /** Virtual money blocked per unit held. */
    fun marginPerUnit(kind: String, price: Double, index: Boolean) = when (kind) {
        "OPT" -> price
        "FUT" -> price * (if (index) INDEX_FUT_MARGIN else STOCK_FUT_MARGIN)
        else -> price / PaperEngine.LEVERAGE
    }

    private fun isIndex(p: PaperPos) = INDICES.any { it.key == p.underKey }

    fun state(b: PaperBook, st: Settings, quotes: Map<String, Quote>, now: ZonedDateTime): RiskState {
        val today = now.toLocalDate()
        fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(IST).toLocalDate()
        val open = b.positions.sumOf { p -> ((quotes[p.key]?.ltp ?: p.lastPrice.takeIf { it > 0 } ?: p.entry) - p.entry) * p.qty * (if (p.long) 1 else -1) }
        val done = b.trades.filter { day(it.closedAt) == today }.sumOf { it.pnl }
        val entries = (b.positions.map { it.id to it.openedAt } + b.trades.map { it.posId to it.openedAt }).filter { day(it.second) == today }.map { it.first }.distinct().size
        val openIds = b.positions.map { it.id }.toSet()
        var streak = 0
        for (g in b.trades.filter { it.posId !in openIds && day(it.closedAt) == today }.groupBy { it.posId }.values.sortedByDescending { l -> l.maxOf { it.closedAt } }) {
            if (g.sumOf { it.pnl } < 0) streak++ else break
        }
        val equity = b.startCapital + b.realized + open
        val used = b.positions.sumOf { marginPerUnit(it.kind, it.entry, isIndex(it)) * it.qty }
        val base = b.startCapital
        val blocked = when {
            done + min(open, 0.0) <= -base * st.dailyLossPct / 100 -> "Daily loss limit reached (open losses count)"
            st.profitTargetPct > 0 && done >= base * st.profitTargetPct / 100 -> "Daily profit target reached"
            streak >= st.maxLosses -> "$streak losses in a row"
            entries >= st.maxTrades -> "Already took ${st.maxTrades} trades today"
            b.positions.size >= st.maxOpen -> "Already holding ${st.maxOpen} positions"
            equity - used <= 0 -> "No free virtual capital"
            else -> null
        }
        return RiskState(blocked, done, open, entries, streak, b.positions.size, equity, (equity - used).coerceAtLeast(0.0))
    }

    /** Units to trade: whole lots that fit both the risk limit and the free virtual money. 0 means it does not fit. */
    fun size(rs: RiskState, riskPct: Double, riskPerUnit: Double, marginPerUnit: Double, lot: Int): Int {
        if (riskPerUnit <= 0 || marginPerUnit <= 0 || lot < 1) return 0
        val byRisk = floor(rs.equity * riskPct / 100 / (riskPerUnit * lot))
        val byCash = floor(rs.free / (marginPerUnit * lot))
        return (min(byRisk, byCash).coerceIn(0.0, 1_000_000.0)).toInt() * lot
    }
}
