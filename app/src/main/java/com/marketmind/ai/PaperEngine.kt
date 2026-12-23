package com.marketmind.ai

import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.math.abs

data class PaperPos(
    val id: Long,
    val symbol: String,
    val key: String,
    val long: Boolean,
    val qty: Int,
    val initQty: Int,
    val entry: Double,
    val stop: Double,
    val target: Double,
    val openedAt: Long,
    val perUnit: Double, // initial risk per share
    val partial: Boolean,
    val grade: String,
    val score: Int,
    val kind: String = "EQ",       // "EQ" = shares, "OPT" = bought option, "FUT" = future
    val label: String = "",        // e.g. NIFTY 26100 CE 30 Dec
    val lot: Int = 1,
    val underKey: String = "",
    val bullish: Boolean = true,    // option positions: CE = bullish, PE = bearish
    val strategy: String = "",
    val regime: String = "",
    val total: Int = 0,             // setup score out of 100, 0 for trades made before scoring existed
    val version: Int = 1,           // strategy version that took the trade
    val rr: Double = 0.0,
    val note: String = "",
    val invalidIf: String = "",
    val lastPrice: Double = 0.0,    // last live price seen, used only if live prices stop
    val lastAt: Long = 0L,
) {
    val isOpt: Boolean get() = kind == "OPT"
    val bullishView: Boolean get() = if (isOpt) bullish else long
}

data class PaperTrade(
    val id: Long,
    val posId: Long,
    val symbol: String,
    val long: Boolean,
    val qty: Int,
    val entry: Double,
    val exit: Double,
    val openedAt: Long,
    val closedAt: Long,
    val pnl: Double,   // net of estimated costs
    val cost: Double,
    val risk: Double,  // planned rupee risk of the whole position
    val reason: String,
    val grade: String,
    val score: Int,
    val kind: String = "EQ",
    val label: String = "",
    val strategy: String = "",
    val regime: String = "",
    val total: Int = 0,
    val version: Int = 1,
    val rr: Double = 0.0,
    val account: String = MAIN,
) {
    val partial: Boolean get() = reason.startsWith("Half")
}

data class PaperBook(
    val startCapital: Double,
    val realized: Double = 0.0,
    val positions: List<PaperPos> = emptyList(),
    val trades: List<PaperTrade> = emptyList(),
    val log: List<String> = emptyList(),
    val cooldown: Map<String, Long> = emptyMap(),
)

data class PaperResult(val book: PaperBook, val events: List<String>)

/**
 * Virtual-money trader. It manages exits on live data and opens the trades chosen by [TradeSelector],
 * with realistic costs and slippage. It never contacts a broker and never places a real order.
 */
object PaperEngine {
    const val SLIP = 0.0002        // 0.02% worse than the quoted price on every fill
    const val COST = 0.0008        // about 0.08% of position value per round trip (brokerage, STT, charges)
    const val LEVERAGE = 3.0       // total open position value cannot exceed 3x equity
    const val OPT_SLIP = 0.005     // options are less liquid: 0.5% worse than the quote
    const val COOLDOWN_MS = 45 * 60_000L

    fun fill(ltp: Double, buying: Boolean): Double = if (buying) ltp * (1 + SLIP) else ltp * (1 - SLIP)

    private fun dayOf(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(IST).toLocalDate()

    fun equity(b: PaperBook, quotes: Map<String, Quote>): Double =
        b.startCapital + b.realized + b.positions.sumOf { p ->
            val l = quotes[p.key]?.ltp ?: p.entry
            (l - p.entry) * p.qty * (if (p.long) 1 else -1)
        }

    /** Estimated all-in cost of an option round trip: flat brokerage, STT on the sell side, exchange charges, GST. */
    fun optCost(entry: Double, exit: Double, q: Int, share: Double): Double {
        val buyV = entry * q
        val sellV = exit * q
        val brokerage = 20.0 * (1 + share) // entry order shared across partial exits, plus this exit order
        val exch = 0.0004 * (buyV + sellV)
        val stt = Costs.OPT_STT * sellV
        return brokerage + exch + stt + 0.18 * (brokerage + exch)
    }

    private fun makeTrade(p: PaperPos, q: Int, ltp: Double, reason: String, nowMs: Long): PaperTrade {
        val exit = if (p.isOpt) ltp * (1 - OPT_SLIP) else fill(ltp, buying = !p.long)
        val dir = if (p.long) 1 else -1
        val cost = Costs.roundTrip(p.kind, p.entry, exit, q, p.long, q.toDouble() / p.initQty)
        val pnl = (exit - p.entry) * q * dir - cost
        return PaperTrade(p.id * 10 + (if (p.partial) 2 else 1), p.id, p.symbol, p.long, q, p.entry, exit, p.openedAt, nowMs, pnl, cost, p.perUnit * p.initQty, reason, p.grade, p.score, p.kind, p.label, p.strategy, p.regime, p.total, p.version, p.rr)
    }

    /** Close one open position by hand at the latest price. */
    fun closeManual(book: PaperBook, id: Long, ltp: Double, now: ZonedDateTime): PaperBook {
        val p = book.positions.firstOrNull { it.id == id } ?: return book
        val nowMs = System.currentTimeMillis()
        val t = makeTrade(p, p.qty, ltp, "Closed by you", nowMs)
        val stamp = "%02d:%02d".format(now.hour, now.minute)
        return book.copy(
            realized = book.realized + t.pnl,
            positions = book.positions.filter { it.id != id },
            trades = book.trades + t,
            log = (book.log + "$stamp Closed ${p.symbol} by hand @ %.2f (%+.0f)".format(t.exit, t.pnl)).takeLast(60),
        )
    }

    /**
     * One decision step. Exits are checked every time. [pick] is the one new trade chosen by [TradeSelector], if any.
     * [scan] is a fresh scan of the market, or null on cycles without one.
     */
    fun step(book: PaperBook, st: Settings, quotes: Map<String, Quote>, scan: List<ScanItem>?, now: ZonedDateTime, pick: Idea? = null, idOffset: Int = 0): PaperResult {
        val nowMs = now.toInstant().toEpochMilli()
        val today = now.toLocalDate()
        val m = now.hour * 60 + now.minute
        val stamp = "%02d:%02d".format(now.hour, now.minute)
        var realized = book.realized
        val trades = ArrayList(book.trades)
        val events = ArrayList<String>()
        val notes = ArrayList<String>()
        val keep = ArrayList<PaperPos>()
        val cd = HashMap(book.cooldown)

        fun closePart(p: PaperPos, q: Int, ltp: Double, reason: String) {
            val t = makeTrade(p, q, ltp, reason, nowMs)
            trades.add(t)
            realized += t.pnl
            events.add("$stamp ${if (p.long) "Sold" else "Bought back"} $q ${p.label.ifBlank { p.symbol }} @ %.2f: $reason (%+.0f)".format(t.exit, t.pnl))
        }

        // ---------------- exits ----------------
        for (p0 in book.positions) {
            val old = dayOf(p0.openedAt).isBefore(today)
            val ltp = quotes[p0.key]?.ltp
            if (ltp == null) {
                // No live price. The stop cannot be checked, so say so, and never leave the position open past the close.
                val last = p0.lastPrice.takeIf { it > 0 }
                val at = if (p0.lastAt > 0) Instant.ofEpochMilli(p0.lastAt).atZone(IST).let { "%02d:%02d".format(it.hour, it.minute) } else "entry"
                val silent = nowMs - maxOf(p0.lastAt, p0.openedAt)
                if (m >= 15 * 60 + 15 || (old && m >= 9 * 60 + 25)) {
                    closePart(p0, p0.qty, last ?: p0.entry, "Square-off at the last known price ($at), live price missing")
                } else {
                    if (silent > 2 * 60_000 && (cd["stale:${p0.id}"] ?: 0L) + 15 * 60_000 < nowMs) {
                        events.add("$stamp WARNING: no live price for ${p0.label.ifBlank { p0.symbol }}. Its stop-loss is not being checked.")
                        cd["stale:${p0.id}"] = nowMs
                    }
                    keep.add(p0)
                }
                continue
            }
            val p = p0.copy(lastPrice = ltp, lastAt = nowMs)
            val dir = if (p.long) 1 else -1
            val r = (ltp - p.entry) * dir / p.perUnit
            val item = scan?.firstOrNull { it.inst.key == p.underKey.ifBlank { p.key } }
            val fresh = item != null && item.setup?.blocks?.isEmpty() != false
            val flipped = item != null && fresh && ((p.bullishView && item.tech.score <= -35) || (!p.bullishView && item.tech.score >= 35))
            val hitStop = if (p.long) ltp <= p.stop else ltp >= p.stop
            val hitTarget = if (p.long) ltp >= p.target else ltp <= p.target
            when {
                old -> closePart(p, p.qty, ltp, "Missed square-off (carried overnight)")
                hitStop -> closePart(p, p.qty, ltp, if (p.partial) "Stop at breakeven" else "Stop-loss")
                hitTarget -> closePart(p, p.qty, ltp, "Target")
                m >= 15 * 60 + 15 -> closePart(p, p.qty, ltp, "Square-off 15:15")
                flipped -> closePart(p, p.qty, ltp, "Signal flipped")
                !p.partial && r >= 1.0 -> {
                    val lot = p.lot.coerceAtLeast(1)
                    val q = (p.qty / lot / 2) * lot
                    if (q >= 1) closePart(p, q, ltp, "Half booked at +1R")
                    keep.add(p.copy(qty = p.qty - q, stop = p.entry, partial = true))
                }
                p.partial && r >= 2.0 && (if (p.long) p.stop < p.entry + p.perUnit else p.stop > p.entry - p.perUnit) -> {
                    keep.add(p.copy(stop = p.entry + dir * p.perUnit))
                    notes.add("$stamp ${p.label.ifBlank { p.symbol }} is +2R: stop trailed to +1R")
                }
                else -> keep.add(p)
            }
        }

        // ---------------- entry ----------------
        if (pick != null && m >= 9 * 60 + 30 && m < 15 * 60) {
            val soFar = book.copy(realized = realized, positions = keep, trades = trades)
            val rs = RiskEngine.state(soFar, st, quotes, now) // checked again, because an exit above may have changed it
            val stopOk = if (pick.long) pick.stop < pick.entry else pick.stop > pick.entry
            val dup = keep.any { it.key == pick.key || it.underKey.ifBlank { it.key } == pick.inst.key }
            if (rs.blocked != null) {
                if ((cd["skip:rules"] ?: 0L) + 30 * 60_000L < nowMs) {
                    notes.add("$stamp No new trade: ${rs.blocked}")
                    cd["skip:rules"] = nowMs
                }
            } else if (stopOk && !dup && pick.qty > 0) {
                val why = pick.setup.groups.filter { it.points * 10 >= it.max * 6 }.sortedByDescending { it.points }.take(3).joinToString("; ") { it.why }
                keep.add(
                    PaperPos(
                        nowMs * 10 + idOffset, pick.inst.symbol, pick.key, pick.long, pick.qty, pick.qty, pick.entry, pick.stop, pick.t2, nowMs, abs(pick.entry - pick.stop),
                        false, pick.grade, pick.techScore, pick.kind, pick.label, pick.lot, pick.inst.key, pick.bullish,
                        pick.setup.strategy, pick.regime, pick.setup.total, st.strategyVersion, pick.netRR, why, pick.invalidIf, pick.entry, nowMs,
                    ),
                )
                cd[pick.inst.key] = nowMs
                events.add(
                    // The reasons can contain a % sign, so they are added after the prices are formatted.
                    "$stamp ${if (pick.long) "Bought" else "Shorted"} ${pick.qty} ${pick.label} " +
                        "@ %.2f, stop %.2f, target %.2f".format(pick.entry, pick.stop, pick.t2) + ". Score ${pick.setup.total} (${pick.setup.label}): $why",
                )
            }
        }

        val newBook = book.copy(
            realized = realized,
            positions = keep,
            trades = trades.takeLast(1000),
            log = (book.log + events + notes).takeLast(200),
            cooldown = cd.filterValues { nowMs - it < 24 * 3600_000L },
        )
        return PaperResult(newBook, events)
    }
}
