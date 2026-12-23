package com.marketmind.ai

import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.min

/** One concrete paper trade the app could take: a stock, an option or a future, with costs already included. */
data class Idea(
    val inst: Instrument, val kind: String, val key: String, val label: String, val long: Boolean, val bullish: Boolean,
    val entry: Double, val stop: Double, val t1: Double, val t2: Double, val lot: Int, val qty: Int,
    val risk: Double, val reward: Double, val cost: Double, val netRR: Double,
    val setup: SetupScore, val grade: String, val techScore: Int, val regime: String, val invalidIf: String,
) {
    /** Setup quality first, then reward after costs. */
    val rank: Double get() = setup.total + 10 * min(netRR, 3.0)
}

data class Reject(
    val id: Long, val symbol: String, val key: String, val bullish: Boolean, val total: Int, val price: Double,
    val stop: Double, val target: Double, val reason: String, val outcome: String = "", val doneAt: Long = 0L,
)

data class Decision(val pick: Idea?, val ideas: List<Idea>, val rejects: List<Reject>)

object TradeSelector {
    private fun spreadPct(bid: Double, ask: Double) = if (bid > 0 && ask > 0) (ask - bid) / ((ask + bid) / 2) * 100 else null

    private class Quoted(
        val kind: String, val key: String, val label: String, val long: Boolean, val fill: Double, val perUnit: Double, val lot: Int, val problem: String?,
    )

    /** Prices the stock, option and future for one setup. Contracts with missing data come back with a [Quoted.problem]. */
    private fun quoted(item: ScanItem, kinds: Set<String>, quotes: Map<String, Quote>, chain: OptChain?, fut: FutContract?, minute: Int): List<Quoted> {
        val out = ArrayList<Quoted>()
        val bull = item.long
        val q = quotes[item.inst.key] ?: return out
        val dist = (q.ltp - item.plan.stop) * (if (bull) 1 else -1) // not positive when the price is already past the stop
        if (dist <= 0) return out
        val sym = item.inst.symbol
        if ("EQ" in kinds && !item.inst.isIndex) {
            val base = (if (bull) q.ask else q.bid).takeIf { it > 0 && abs(it / q.ltp - 1) < 0.01 } ?: q.ltp
            val s = spreadPct(q.bid, q.ask)
            out += Quoted("EQ", item.inst.key, sym, bull, PaperEngine.fill(base, bull), dist, 1, if (s != null && s > 0.3) "the gap between buy and sell prices is too wide" else null)
        }
        if ("FUT" in kinds && fut != null) {
            val f = quotes[fut.ticker]
            val s = f?.let { spreadPct(it.bid, it.ask) }
            val base = f?.let { (if (bull) it.ask else it.bid).takeIf { p -> p > 0 } ?: it.ltp } ?: 0.0
            out += Quoted(
                "FUT", fut.ticker, "$sym ${fut.expiry.toString().takeLast(5)} FUT", bull, PaperEngine.fill(base, bull), dist, fut.lot,
                when { f == null || System.currentTimeMillis() - f.at > ScoreEngine.QUOTE_MAX_AGE -> "no live futures price"; s == null -> "no buy and sell quotes for the future"; s > 0.15 -> "the futures market is too thin"; else -> null },
            )
        }
        if ("OPT" in kinds && chain != null) {
            val k = chain.strikes.minByOrNull { abs(it.strike - q.ltp) }
            val key = if (bull) k?.callKey else k?.putKey
            if (k != null && key != null) {
                val live = quotes[key]
                val ltp = live?.ltp ?: if (bull) k.callLtp else k.putLtp
                val ask = live?.ask?.takeIf { it > 0 } ?: if (bull) k.callAsk else k.putAsk
                val bid = live?.bid?.takeIf { it > 0 } ?: if (bull) k.callBid else k.putBid
                val vol = if (bull) k.callVol else k.putVol
                val delta = abs(if (bull) k.callDelta else k.putDelta)
                val s = spreadPct(bid, ask)
                val fill = (if (ask > 0) ask else ltp) * (1 + PaperEngine.OPT_SLIP)
                val per = (delta * dist).coerceIn(fill * 0.12, fill * 0.35)
                out += Quoted(
                    "OPT", key, "$sym ${"%.0f".format(k.strike)} ${if (bull) "CE" else "PE"} ${chain.expiry.takeLast(5)}", true, fill, per, chain.lot,
                    when {
                        live == null || System.currentTimeMillis() - live.at > ScoreEngine.QUOTE_MAX_AGE -> "no live option price"
                        chain.lot < 1 -> "the option lot size is unknown"
                        System.currentTimeMillis() - chain.at > ScoreEngine.CHAIN_MAX_AGE -> "option prices are old"
                        delta < 0.2 || delta > 0.9 -> "the option's delta could not be worked out"
                        ltp < 5 -> "the option premium is under 5"
                        s == null -> "no buy and sell quotes for the option"
                        s > (if (item.inst.isIndex) 1.5 else 3.0) -> "the option's buy and sell prices are too far apart"
                        vol <= 0 -> "the option has not traded today"
                        minute >= 14 * 60 + 30 -> "too late in the day to buy an option"
                        else -> null
                    },
                )
            }
        }
        return out
    }

    /**
     * Compares every setup and picks at most one trade for this account. [others] are positions in the other paper account,
     * so the two accounts never hold opposite views on the same thing.
     */
    fun decide(
        acct: String, book: PaperBook, others: List<PaperPos>, st: Settings, scan: List<ScanItem>, quotes: Map<String, Quote>,
        chains: Map<String, OptChain>, futs: Map<String, FutContract>, regime: String, now: ZonedDateTime,
    ): Decision {
        val nowMs = now.toInstant().toEpochMilli()
        val minute = now.hour * 60 + now.minute
        val rejects = ArrayList<Reject>()
        val ideas = ArrayList<Idea>()
        val rs = RiskEngine.state(book, st, quotes, now)
        val kinds = when {
            acct == FNO -> setOf("OPT", "FUT")
            st.fnoAccount -> setOf("EQ")
            else -> setOf("EQ", "OPT", "FUT")
        }
        val idx = scan.filter { it.inst.isIndex }.map { it.tech.score }
        val bias = if (idx.isEmpty()) 0 else idx.average().let { if (it >= 35) 1 else if (it <= -35) -1 else 0 }

        for (item in scan) {
            val s = item.setup ?: continue
            if (acct == MAIN && item.inst.isIndex && kinds == setOf("EQ")) continue // an index has no shares to buy
            fun no(why: String) {
                // Only near misses are worth following up. Hopeless setups would drown them out.
                if (s.total >= st.minScore - 15) rejects += Reject(
                    nowMs * 1000 + (item.inst.key.hashCode() and 0x3FF), item.inst.symbol, item.inst.key, item.long, s.total,
                    quotes[item.inst.key]?.ltp ?: item.plan.entry, item.plan.stop, item.plan.t2, why,
                )
            }
            val under = item.inst.key
            val held = book.positions.filter { it.underKey.ifBlank { it.key } == under }
            val opposite = (book.positions + others).any { it.underKey.ifBlank { it.key } == under && it.bullishView != item.long }
            when {
                s.blocks.isNotEmpty() -> { no(s.blocks.first()); continue }
                s.total < st.minScore -> { no("Score ${s.total} is below your minimum of ${st.minScore}"); continue }
                s.strategy in st.pausedStrategies -> { no("You paused the strategy \"${s.strategy}\""); continue }
                rs.blocked != null -> { no(rs.blocked); continue }
                held.isNotEmpty() -> { no("Already holding ${item.inst.symbol}"); continue }
                opposite -> { no("Conflicts with an open paper position"); continue }
                !item.inst.isIndex && bias != 0 && (bias == 1) != item.long -> { no("Goes against the index trend"); continue }
                item.inst.isIndex && book.positions.any { p -> INDICES.any { it.key == p.underKey } && p.bullishView == item.long } -> { no("Another index position already covers this move"); continue }
                (book.cooldown[under] ?: 0L) + PaperEngine.COOLDOWN_MS > nowMs -> { no("Traded ${item.inst.symbol} in the last 45 minutes"); continue }
            }
            val options = quoted(item, kinds, quotes, chains[under], futs[under], minute)
            if (options.isEmpty()) { no(if (acct == FNO) "No option or futures data for ${item.inst.symbol}" else "No live price"); continue }
            var why: String? = null
            var added = false
            for (x in options) {
                if (x.problem != null) { why = why ?: x.problem.replaceFirstChar { it.uppercase() }; continue }
                val dir = if (x.long) 1 else -1
                val t1 = x.fill + dir * x.perUnit
                val t2 = x.fill + dir * x.perUnit * st.rr
                val stop = x.fill - dir * x.perUnit
                val margin = RiskEngine.marginPerUnit(x.kind, x.fill, item.inst.isIndex)
                val qty = RiskEngine.size(rs, st.riskPct, x.perUnit, margin, x.lot)
                if (qty < 1) { why = "One lot of ${x.label} does not fit the risk limit or free capital"; continue }
                val cost = Costs.roundTrip(x.kind, x.fill, t2, qty, x.long) + t2 * qty * Costs.slip(x.kind)
                val risk = x.perUnit * qty
                val reward = x.perUnit * st.rr * qty - cost
                val rr = reward / (risk + cost)
                if (rr < st.minRR) { why = "Reward is only %.1f times the risk after costs".format(rr); continue }
                added = true
                ideas += Idea(
                    item.inst, x.kind, x.key, x.label, x.long, item.long, x.fill, stop, t1, t2, x.lot, qty, risk, reward, cost, rr, s, item.grade, item.tech.score, regime,
                    "${item.inst.symbol} ${if (item.long) "falls below" else "rises above"} %,.2f, or the trend signal reverses".format(item.plan.stop),
                )
            }
            if (!added) no(why ?: "No tradable contract")
        }
        val pick = ideas.maxByOrNull { it.rank }
        // Setups that passed but lost out to a better one are recorded too.
        ideas.filter { pick != null && it.inst.key != pick.inst.key }.distinctBy { it.inst.key }.forEach { i ->
            rejects += Reject(nowMs * 1000 + 1024 + (i.inst.key.hashCode() and 0x3FF), i.inst.symbol, i.inst.key, i.bullish, i.setup.total,
                quotes[i.inst.key]?.ltp ?: i.entry, scan.first { it.inst.key == i.inst.key }.plan.stop, scan.first { it.inst.key == i.inst.key }.plan.t2, "${pick!!.label} ranked higher")
        }
        return Decision(pick, ideas.sortedByDescending { it.rank }, rejects)
    }
}

/** Follows rejected setups to see what the price did next, so the rules can be judged fairly. */
object RejectBook {
    fun add(old: List<Reject>, fresh: List<Reject>): List<Reject> {
        val out = ArrayList(old)
        for (r in fresh) {
            // One entry per symbol and direction every 45 minutes.
            if (out.none { it.key == r.key && it.bullish == r.bullish && r.id / 1000 - it.id / 1000 < 45 * 60_000L }) out += r
        }
        return out.takeLast(400)
    }

    fun follow(l: List<Reject>, quotes: Map<String, Quote>, now: ZonedDateTime): List<Reject> {
        val ms = now.toInstant().toEpochMilli()
        val closing = now.hour * 60 + now.minute >= 15 * 60 + 15
        return l.map { r ->
            if (r.outcome.isNotEmpty()) return@map r
            val day = java.time.Instant.ofEpochMilli(r.id / 1000).atZone(IST).toLocalDate()
            if (day.isBefore(now.toLocalDate())) return@map r.copy(outcome = "Not known", doneAt = ms)
            val p = quotes[r.key]?.ltp ?: return@map r
            val dir = if (r.bullish) 1 else -1
            when {
                (p - r.target) * dir >= 0 -> r.copy(outcome = "Would have hit the target", doneAt = ms)
                (p - r.stop) * dir <= 0 -> r.copy(outcome = "Would have hit the stop", doneAt = ms)
                closing -> r.copy(outcome = if ((p - r.price) * dir > 0) "Ended slightly up" else "Ended slightly down", doneAt = ms)
                else -> r
            }
        }
    }
}
