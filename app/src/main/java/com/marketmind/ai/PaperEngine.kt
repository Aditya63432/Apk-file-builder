package com.marketmind.ai

import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min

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
)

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
 * Virtual-money trader. It makes buy and sell decisions on live data using the same A-grade setup rules as the
 * alerts, with realistic costs and slippage. It never contacts a broker and never places a real order.
 */
object PaperEngine {
    const val SLIP = 0.0002        // 0.02% worse than the quoted price on every fill
    const val COST = 0.0008        // about 0.08% of position value per round trip (brokerage, STT, charges)
    const val MAX_OPEN = 3
    const val LEVERAGE = 3.0       // total open position value cannot exceed 3x equity
    const val COOLDOWN_MS = 45 * 60_000L

    fun fill(ltp: Double, buying: Boolean): Double = if (buying) ltp * (1 + SLIP) else ltp * (1 - SLIP)

    private fun dayOf(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(IST).toLocalDate()

    fun equity(b: PaperBook, quotes: Map<String, Quote>): Double =
        b.startCapital + b.realized + b.positions.sumOf { p ->
            val l = quotes[p.key]?.ltp ?: p.entry
            (l - p.entry) * p.qty * (if (p.long) 1 else -1)
        }

    private fun makeTrade(p: PaperPos, q: Int, ltp: Double, reason: String, nowMs: Long, seq: Int): PaperTrade {
        val exit = fill(ltp, buying = !p.long)
        val dir = if (p.long) 1 else -1
        val cost = COST * p.entry * q
        val pnl = (exit - p.entry) * q * dir - cost
        return PaperTrade(nowMs * 100 + seq, p.id, p.symbol, p.long, q, p.entry, exit, p.openedAt, nowMs, pnl, cost, p.perUnit * p.initQty, reason, p.grade, p.score)
    }

    /** Close one open position by hand at the latest price. */
    fun closeManual(book: PaperBook, id: Long, ltp: Double, now: ZonedDateTime): PaperBook {
        val p = book.positions.firstOrNull { it.id == id } ?: return book
        val nowMs = System.currentTimeMillis()
        val t = makeTrade(p, p.qty, ltp, "Closed by you", nowMs, 0)
        val stamp = "%02d:%02d".format(now.hour, now.minute)
        return book.copy(
            realized = book.realized + t.pnl,
            positions = book.positions.filter { it.id != id },
            trades = book.trades + t,
            log = (book.log + "$stamp Closed ${p.symbol} by hand @ %.2f (%+.0f)".format(t.exit, t.pnl)).takeLast(60),
        )
    }

    /**
     * One decision step. [scan] is a fresh scan of the market (or null on cycles without one).
     * Exits are checked every step. New entries are only considered when [scan] is present.
     */
    fun step(book: PaperBook, st: Settings, quotes: Map<String, Quote>, scan: List<ScanItem>?, now: ZonedDateTime): PaperResult {
        val nowMs = System.currentTimeMillis()
        val today = now.toLocalDate()
        val m = now.hour * 60 + now.minute
        val stamp = "%02d:%02d".format(now.hour, now.minute)
        var realized = book.realized
        val trades = ArrayList(book.trades)
        val events = ArrayList<String>()
        val notes = ArrayList<String>()
        val keep = ArrayList<PaperPos>()
        val cd = HashMap(book.cooldown)
        var seq = 0

        fun closePart(p: PaperPos, q: Int, ltp: Double, reason: String) {
            val t = makeTrade(p, q, ltp, reason, nowMs, seq++)
            trades.add(t)
            realized += t.pnl
            events.add("$stamp ${if (p.long) "Sold" else "Bought back"} $q ${p.symbol} @ %.2f: $reason (%+.0f)".format(t.exit, t.pnl))
        }

        // ---------------- exits ----------------
        for (p in book.positions) {
            val ltp = quotes[p.key]?.ltp
            if (ltp == null) {
                keep.add(p)
                continue
            }
            val dir = if (p.long) 1 else -1
            val r = (ltp - p.entry) * dir / p.perUnit
            val item = scan?.firstOrNull { it.inst.key == p.key }
            val flipped = item != null && ((p.long && item.tech.score <= -35) || (!p.long && item.tech.score >= 35))
            val hitStop = if (p.long) ltp <= p.stop else ltp >= p.stop
            val hitTarget = if (p.long) ltp >= p.target else ltp <= p.target
            when {
                dayOf(p.openedAt).isBefore(today) -> closePart(p, p.qty, ltp, "Missed square-off (carried overnight)")
                hitStop -> closePart(p, p.qty, ltp, if (p.partial) "Stop at breakeven" else "Stop-loss")
                hitTarget -> closePart(p, p.qty, ltp, "Target")
                m >= 15 * 60 + 15 -> closePart(p, p.qty, ltp, "Square-off 15:15")
                flipped -> closePart(p, p.qty, ltp, "Signal flipped")
                !p.partial && r >= 1.0 -> {
                    val q = p.qty / 2
                    if (q >= 1) closePart(p, q, ltp, "Half booked at +1R")
                    keep.add(p.copy(qty = p.qty - q, stop = p.entry, partial = true))
                }
                p.partial && r >= 2.0 && (if (p.long) p.stop < p.entry + p.perUnit else p.stop > p.entry - p.perUnit) -> {
                    keep.add(p.copy(stop = p.entry + dir * p.perUnit))
                    notes.add("$stamp ${p.symbol} is +2R: stop trailed to +1R")
                }
                else -> keep.add(p)
            }
        }

        // ---------------- entries ----------------
        if (scan != null && m >= 9 * 60 + 30 && m < 15 * 60) {
            val limit = book.startCapital * st.dailyLossPct / 100
            val dayPnl = trades.filter { dayOf(it.closedAt) == today }.sumOf { it.pnl }
            var streak = 0
            for (t in trades.filter { !it.partial }.sortedByDescending { it.closedAt }) {
                if (dayOf(t.closedAt) != today) break
                if (t.pnl < 0) streak++ else break
            }
            var entriesToday = (keep.map { it.id to it.openedAt } + trades.map { it.posId to it.openedAt })
                .filter { dayOf(it.second) == today }.map { it.first }.distinct().size

            val idxScores = scan.filter { it.inst.isIndex }.map { it.tech.score }
            val idxAvg: Double? = if (idxScores.isEmpty()) null else idxScores.average()
            val bias = when {
                idxAvg == null -> 0
                idxAvg >= 35 -> 1
                idxAvg <= -35 -> -1
                else -> 0
            }

            if (dayPnl <= -limit || streak >= st.maxLosses) {
                if ((cd["skip:rules"] ?: 0L) + 30 * 60_000L < nowMs) {
                    notes.add("$stamp No new entries: your daily rules say stop (loss limit or losing streak reached)")
                    cd["skip:rules"] = nowMs
                }
            } else {
                val eq = equity(PaperBook(book.startCapital, realized, keep, trades), quotes)
                val candidates = scan
                    .filter { !it.inst.isIndex && it.tech.signal != "WAIT" && abs(it.tech.score) >= 50 && it.grade == "A" }
                    .sortedByDescending { abs(it.tech.score) }
                for (c in candidates) {
                    if (keep.size >= MAX_OPEN || entriesToday >= st.maxTrades) break
                    val sym = c.inst.symbol
                    if (keep.any { it.key == c.inst.key }) continue
                    if ((cd[c.inst.key] ?: 0L) + COOLDOWN_MS > nowMs) continue
                    val aligned = bias == 0 || (bias == 1) == c.long
                    if (!aligned) {
                        if ((cd["skip:$sym"] ?: 0L) + 30 * 60_000L < nowMs) {
                            notes.add("$stamp Skipped ${if (c.long) "LONG" else "SHORT"} $sym: goes against the index trend")
                            cd["skip:$sym"] = nowMs
                        }
                        continue
                    }
                    val ltp = quotes[c.inst.key]?.ltp ?: continue
                    val fillP = fill(ltp, buying = c.long)
                    val stop = c.plan.stop
                    if ((c.long && stop >= fillP) || (!c.long && stop <= fillP)) continue
                    val perUnit = abs(fillP - stop)
                    if (perUnit <= 0.0) continue
                    var qty = floor(eq * st.riskPct / 100 / perUnit).toInt()
                    val room = eq * LEVERAGE - keep.sumOf { it.qty * it.entry }
                    qty = min(qty, floor(room / fillP).toInt())
                    if (qty < 1) {
                        if ((cd["skip:$sym"] ?: 0L) + 30 * 60_000L < nowMs) {
                            notes.add("$stamp Skipped $sym: position size works out to 0 with your risk rules")
                            cd["skip:$sym"] = nowMs
                        }
                        continue
                    }
                    val dir = if (c.long) 1 else -1
                    val target = fillP + dir * perUnit * st.rr
                    keep.add(PaperPos(nowMs + keep.size, sym, c.inst.key, c.long, qty, qty, fillP, stop, target, nowMs, perUnit, false, c.grade, c.tech.score))
                    cd[c.inst.key] = nowMs
                    entriesToday++
                    val prices = "@ %.2f, stop %.2f, target %.2f".format(fillP, stop, target)
                    events.add(
                        "$stamp ${if (c.long) "Bought" else "Shorted"} $qty $sym $prices. Grade ${c.grade}, score ${c.tech.score}: ${c.tech.reasons.take(2).joinToString("; ")}",
                    )
                }
            }
        }

        val newBook = book.copy(
            realized = realized,
            positions = keep,
            trades = trades.takeLast(1000),
            log = (book.log + events + notes).takeLast(60),
            cooldown = cd,
        )
        return PaperResult(newBook, events)
    }
}
