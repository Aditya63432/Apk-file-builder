package com.marketmind.ai

import org.junit.Assert.*
import org.junit.Test

class TradingTest {
    private val st = Settings()
    private val now = Fx.at(10, 30)
    private val ms = Fx.ms(now)
    private val fut = FutContract("NSE:NIFTY26DECFUT", "NIFTY", java.time.LocalDate.of(2026, 12, 29), 65)

    private fun decide(items: List<ScanItem>, acct: String = MAIN, book: PaperBook = PaperBook(100000.0), others: List<PaperPos> = emptyList(), s: Settings = st,
        q: Map<String, Quote> = items.associate { it.inst.key to Fx.quote(it.plan.entry) }, ch: Map<String, OptChain> = emptyMap(), f: Map<String, FutContract> = emptyMap(), at: java.time.ZonedDateTime = now) =
        TradeSelector.decide(acct, book, others, s, items, q, ch, f, "Bullish", at)

    private fun pos(id: Long = 1, long: Boolean = true, entry: Double = 100.0, stop: Double = 95.0, target: Double = 110.0, qty: Int = 10, key: String = "k", last: Long = ms, partial: Boolean = false, opened: Long = ms - 3600_000) =
        PaperPos(id, "ABC", key, long, qty, qty, entry, stop, target, opened, 5.0, partial, "A", 60, underKey = key, bullish = long, total = 85, lastPrice = entry, lastAt = last)

    private fun step(p: PaperPos, price: Double?, at: java.time.ZonedDateTime = now) =
        PaperEngine.step(PaperBook(100000.0, positions = listOf(p)), st, if (price == null) emptyMap() else mapOf(p.key to Quote(price, null)), null, at)

    // ---------------- choosing ----------------
    @Test fun picksTheBestAndRecordsWhyOthersLost() {
        val b = Instrument("DEF", "", "NSE_EQ|DEF")
        val d = decide(listOf(Fx.scan(Fx.stock, 82), Fx.scan(b, 91), Fx.scan(Instrument("LOW", "", "low"), 70), Fx.scan(Instrument("BAD", "", "bad"), 30)))
        assertEquals("DEF", d.pick!!.inst.symbol)
        assertTrue(d.rejects.any { it.symbol == "ABC" && it.reason.contains("ranked higher") })
        assertTrue(d.rejects.any { it.symbol == "LOW" && it.reason.contains("below your minimum") })
        assertTrue(d.rejects.none { it.symbol == "BAD" })
    }

    @Test fun sizeRespectsRiskAndCostsLowerTheReward() {
        val p = decide(listOf(Fx.scan(Fx.stock, 85))).pick!!
        assertTrue(p.risk <= 1000.0 + 1e-6); assertTrue(p.risk > 900)
        assertTrue(p.netRR < st.rr && p.netRR > 1.3); assertTrue(p.stop < p.entry && p.t1 > p.entry && p.t2 > p.t1)
        val s = decide(listOf(Fx.scan(Fx.stock, 85, long = false))).pick!!
        assertTrue(!s.long && s.stop > s.entry && s.t2 < s.entry)
    }

    @Test fun blocksStaleDuplicateConflictingAndPaused() {
        fun why(vararg i: ScanItem, book: PaperBook = PaperBook(100000.0), others: List<PaperPos> = emptyList(), s: Settings = st) = decide(i.toList(), book = book, others = others, s = s).let { assertNull(it.pick); it.rejects.first().reason }
        assertTrue(why(Fx.scan(Fx.stock, 95, blocks = listOf("No live price in the last 60 seconds"))).contains("No live price"))
        assertTrue(why(Fx.scan(Fx.stock, 95), book = PaperBook(100000.0, positions = listOf(pos(key = Fx.stock.key)))).contains("Already holding"))
        assertTrue(why(Fx.scan(Fx.stock, 95), others = listOf(pos(key = Fx.stock.key, long = false))).contains("Conflicts"))
        assertTrue(why(Fx.scan(Fx.stock, 95), book = PaperBook(100000.0, cooldown = mapOf(Fx.stock.key to ms - 60_000))).contains("45 minutes"))
        assertTrue(why(Fx.scan(Fx.stock, 95), s = st.copy(pausedStrategies = setOf("Trend continuation"))).contains("paused"))
        assertTrue(why(Fx.scan(Fx.stock, 95, dist = 0.5)).contains("Reward is only"))
        assertTrue(decide(listOf(Fx.scan(Fx.nifty, 30, long = false, ltp = 26000.0, dist = 60.0), Fx.scan(Fx.stock, 95))).rejects.any { it.reason.contains("index trend") })
    }

    @Test fun noQuotesMeansNoDerivativeTrade() {
        val i = listOf(Fx.scan(Fx.nifty, 90, ltp = 26000.0, dist = 60.0))
        val s = st; val b = PaperBook(1_000_000.0)
        assertNull(decide(i, FNO, b, q = mapOf(Fx.nifty.key to Fx.quote(26000.0)), ch = mapOf(Fx.nifty.key to Fx.chain(26000.0, 65))).pick) // no live option price
        val q = mapOf(Fx.nifty.key to Fx.quote(26000.0), "C0" to Quote(150.0, null))
        assertNull(decide(i, FNO, b, q = q).pick)
        assertNull(decide(i, FNO, b, q = q, ch = mapOf(Fx.nifty.key to Fx.chain(26000.0, 65, bid = 0.0))).pick)
        assertNull(decide(i, FNO, b, q = q, ch = mapOf(Fx.nifty.key to Fx.chain(26000.0, 0))).pick)
        assertNull(decide(i, FNO, b, q = q, ch = mapOf(Fx.nifty.key to Fx.chain(26000.0, 65, vol = 0.0))).pick)
        assertNull(decide(i, FNO, b, q = q, f = mapOf(Fx.nifty.key to fut)).pick)
        assertNull(decide(i, FNO, b, q = q, ch = mapOf(Fx.nifty.key to Fx.chain(26000.0, 65)), at = Fx.at(14, 45)).pick)
        assertNull(decide(i, MAIN, q = q).pick)
        assertEquals(st, s)
    }

    @Test fun derivativesTradeInWholeLotsWithinLimits() {
        val i = listOf(Fx.scan(Fx.nifty, 90, ltp = 26000.0, dist = 120.0)); val b = PaperBook(1_000_000.0)
        val q = mapOf(Fx.nifty.key to Fx.quote(26000.0), fut.ticker to Fx.quote(26050.0, 2.0), "C0" to Quote(150.0, null))
        val d = decide(i, FNO, b, q = q, ch = mapOf(Fx.nifty.key to Fx.chain(26000.0, 65)), f = mapOf(Fx.nifty.key to fut))
        assertEquals(setOf("OPT", "FUT"), d.ideas.map { it.kind }.toSet())
        d.ideas.forEach { assertEquals(0, it.qty % 65); assertTrue(it.qty > 0); assertTrue(it.risk <= 10_000.0 + 1e-6) }
        // One lot is too big for a small account, so it is refused, not forced.
        val small = decide(i, FNO, PaperBook(100000.0), q = q, f = mapOf(Fx.nifty.key to fut))
        assertNull(small.pick); assertTrue(small.rejects.first().reason.contains("does not fit"))
    }

    @Test fun futureIsRefusedWhenCostsEatTheTarget() {
        val i = listOf(Fx.scan(Fx.nifty, 90, ltp = 26000.0, dist = 60.0))
        val d = decide(i, FNO, PaperBook(1_000_000.0), q = mapOf(Fx.nifty.key to Fx.quote(26000.0), fut.ticker to Fx.quote(26050.0, 2.0)), f = mapOf(Fx.nifty.key to fut))
        assertNull(d.pick); assertTrue(d.rejects.first().reason.contains("after costs"))
    }

    @Test fun reasonsWithPercentSignsAreSafe() {
        val pick = decide(listOf(Fx.scan(Fx.stock, 85))).pick!!
        val p = pick.copy(setup = pick.setup.copy(groups = listOf(GroupScore("India VIX", 10, 10, true, "VIX 13.0 (-1.2% today)"))))
        val r = PaperEngine.step(PaperBook(100000.0), st, mapOf(Fx.stock.key to Fx.quote(1000.0)), null, now, p)
        assertTrue(r.events.single().contains("(-1.2% today)"))
    }

    @Test fun oneIndexPositionPerDirection() {
        val held = pos(key = "fut").copy(underKey = Fx.nifty.key, kind = "FUT")
        val d = decide(listOf(Fx.scan(INDICES[2], 95, ltp = 85000.0, dist = 200.0)), FNO, PaperBook(1_000_000.0, positions = listOf(held)), q = mapOf(INDICES[2].key to Fx.quote(85000.0)))
        assertTrue(d.rejects.first().reason.contains("Another index position"))
    }

    // ---------------- risk ----------------
    @Test fun riskLimits() {
        fun r(b: PaperBook, s: Settings = st, q: Map<String, Quote> = emptyMap()) = RiskEngine.state(b, s, q, now)
        assertNull(r(PaperBook(100000.0)).blocked)
        assertTrue(r(PaperBook(100000.0, trades = listOf(Fx.trade(1, -3000.0, closed = ms)))).blocked!!.contains("Daily loss"))
        assertTrue(r(PaperBook(100000.0, positions = listOf(pos(qty = 700))), q = mapOf("k" to Quote(95.5, null))).blocked!!.contains("Daily loss")) // open loss counts
        assertTrue(r(PaperBook(100000.0, trades = (1L..3).map { Fx.trade(it, -10.0, closed = ms + it) })).blocked!!.contains("losses in a row"))
        assertTrue(r(PaperBook(100000.0, trades = (1L..5).map { Fx.trade(it, 10.0, closed = ms) })).blocked!!.contains("trades today"))
        assertTrue(r(PaperBook(100000.0, positions = (1L..3).map { pos(it) })).blocked!!.contains("Already holding"))
        assertTrue(r(PaperBook(100000.0, trades = listOf(Fx.trade(1, 2100.0, closed = ms))), st.copy(profitTargetPct = 2.0)).blocked!!.contains("profit target"))
        assertNull(r(PaperBook(100000.0, trades = listOf(Fx.trade(1, -9000.0, closed = ms - 86_400_000)))).blocked) // yesterday does not count
        val halves = listOf(Fx.trade(1, 500.0, true, ms), Fx.trade(1, -20.0, false, ms + 1))
        assertEquals(0, r(PaperBook(100000.0, trades = halves)).streak) // a winner with a small second half is not a loss
    }

    @Test fun sizing() {
        val rs = RiskState(null, 0.0, 0.0, 0, 0, 0, 100000.0, 100000.0)
        assertEquals(200, RiskEngine.size(rs, 1.0, 5.0, 100.0, 1)); assertEquals(195, RiskEngine.size(rs, 1.0, 5.0, 100.0, 65))
        assertEquals(0, RiskEngine.size(rs, 1.0, 40.0, 100.0, 65)); assertEquals(10, RiskEngine.size(rs.copy(free = 1000.0), 1.0, 5.0, 100.0, 1))
        assertEquals(0, RiskEngine.size(rs, 1.0, 0.0, 100.0, 1))
    }

    @Test fun costs() {
        // Option: brokerage 40, exchange 0.04% of 1,00,000 + 1,00,000, tax 0.15% of the sale, GST on the first two.
        assertEquals(40 + 80 + 150 + 0.18 * 120, Costs.roundTrip("OPT", 100.0, 100.0, 1000, true), 0.01)
        val f = Costs.roundTrip("FUT", 26000.0, 26000.0, 65, true)
        assertTrue("$f", f > 0.0005 * 26000 * 65 && f < 1100)
        assertEquals(80.0, Costs.roundTrip("EQ", 100.0, 110.0, 1000, true), 0.01)
    }

    // ---------------- exits ----------------
    @Test fun stopTargetAndSquareOff() {
        fun reason(p: PaperPos, x: Double?, at: java.time.ZonedDateTime = now) = step(p, x, at).book.trades.last().reason
        assertEquals("Stop-loss", reason(pos(), 94.0)); assertEquals("Target", reason(pos(), 111.0))
        assertEquals("Stop-loss", reason(pos(long = false, stop = 105.0, target = 90.0), 106.0)); assertEquals("Target", reason(pos(long = false, stop = 105.0, target = 90.0), 89.0))
        assertEquals("Square-off 15:15", reason(pos(), 101.0, Fx.at(15, 15)))
        assertTrue(step(pos(), 94.0).book.realized < -60.0) // loss plus costs
        assertTrue(step(pos(), 101.0).book.positions.size == 1)
    }

    @Test fun halfThenBreakeven() {
        val a = step(pos(), 105.5).book
        assertEquals(5, a.positions[0].qty); assertEquals(100.0, a.positions[0].stop, 0.0); assertTrue(a.positions[0].partial)
        val b = PaperEngine.step(a, st, mapOf("k" to Quote(99.0, null)), null, now.plusMinutes(5)).book
        assertTrue(b.positions.isEmpty()); assertEquals(2, b.trades.map { it.id }.distinct().size); assertEquals(1, Learning.closed(b.trades, emptySet()).size)
        assertEquals(a.realized + b.trades.last().pnl, b.realized, 1e-9)
    }

    @Test fun missingPriceWarnsThenClosesAtTheEnd() {
        val quiet = step(pos(last = ms - 5 * 60_000), null)
        assertEquals(1, quiet.book.positions.size); assertTrue(quiet.events.single().contains("WARNING"))
        val again = PaperEngine.step(quiet.book, st, emptyMap(), null, now.plusMinutes(1))
        assertTrue(again.events.isEmpty()) // not repeated every cycle
        val end = step(pos(last = ms), null, Fx.at(15, 20))
        assertTrue(end.book.positions.isEmpty()); assertTrue(end.book.trades.single().reason.contains("last known price (10:30)"))
    }

    @Test fun positionLeftFromYesterdayIsClosed() {
        val old = pos(opened = ms - 86_400_000)
        assertTrue(step(old, 101.0).book.trades.single().reason.contains("carried overnight"))
        assertTrue(step(old, null, Fx.at(9, 30)).book.positions.isEmpty())
    }

    @Test fun entryIsStoredWithItsReasonsAndNotRepeated() {
        val pick = decide(listOf(Fx.scan(Fx.stock, 85))).pick
        val a = PaperEngine.step(PaperBook(100000.0), st, mapOf(Fx.stock.key to Fx.quote(1000.0)), null, now, pick).book
        val p = a.positions.single()
        assertEquals(85, p.total); assertEquals(2, p.version); assertTrue(p.invalidIf.contains("falls below"))
        val b = PaperEngine.step(a, st, mapOf(Fx.stock.key to Fx.quote(1000.0)), null, now.plusSeconds(15), pick).book
        assertEquals(1, b.positions.size)
        assertTrue(PaperEngine.step(PaperBook(100000.0), st, emptyMap(), null, Fx.at(15, 5), pick).book.positions.isEmpty())
        assertEquals(b, PaperCodec.decode(PaperCodec.encode(b))) // survives a restart
    }

    // ---------------- rejected setups ----------------
    @Test fun rejectsAreFollowedToAnOutcome() {
        val r = Reject(ms * 1000, "ABC", "k", true, 75, 100.0, 95.0, 110.0, "x")
        val l = RejectBook.add(listOf(r), listOf(r.copy(id = r.id + 60_000_000), r.copy(id = r.id + 46 * 60_000_000L)))
        assertEquals(2, l.size)
        assertEquals("Would have hit the target", RejectBook.follow(listOf(r), mapOf("k" to Quote(111.0, null)), now)[0].outcome)
        assertEquals("Would have hit the stop", RejectBook.follow(listOf(r), mapOf("k" to Quote(94.0, null)), now)[0].outcome)
        assertEquals("", RejectBook.follow(listOf(r), emptyMap(), now)[0].outcome)
        assertEquals("Not known", RejectBook.follow(listOf(r), emptyMap(), now.plusDays(1))[0].outcome)
    }

    // ---------------- learning ----------------
    @Test fun halvesCountOnce() {
        val l = listOf(Fx.trade(1, 500.0, true), Fx.trade(1, -20.0), Fx.trade(2, 500.0, true), Fx.trade(2, 900.0), Fx.trade(3, -1000.0))
        assertEquals(3, PerfStats.of(l)!!.trades); assertEquals(200.0 / 3, PerfStats.of(l)!!.winRate, 0.01)
        assertEquals(2, PerfStats.of(l, setOf(2L))!!.trades)
        val s = Learning.stat("", Learning.closed(l, emptySet()))
        assertEquals(1.88, s.profitFactor!!, 0.001); assertEquals(1000.0, s.maxDrawdown, 0.01); assertEquals(2, s.winStreak); assertEquals(1, s.lossStreak)
    }

    private fun many(n: Int, r: (Int) -> Double, total: Int = 85, strategy: String = "S", from: Int = 0) = (1..n).map { Fx.trade((from + it).toLong(), r(it) * 100, strategy = strategy, total = total) }

    @Test fun noRuleChangeFromFewTradesOrLuck() {
        fun p(l: List<PaperTrade>, s: Settings = st) = Learning.proposals(Learning.closed(l, emptySet()), s)
        assertTrue(p(many(30, { -1.0 })).isEmpty())          // enough to judge, but nothing newer to check against
        assertEquals(1, p(many(45, { -0.5 })).size)          // lost early and lost again later
        assertTrue(p(many(45, { if (it <= 31) -0.5 else 0.5 })).isEmpty()) // the later trades disagree
        assertTrue(p(many(45, { 0.5 })).isEmpty())
        assertTrue(p(many(45, { -0.5 }), st.copy(strategyVersion = 3)).isEmpty()) // trades of an older version are not mixed in
        assertTrue(p(many(45, { -0.5 }), st.copy(pausedStrategies = setOf("S"))).isEmpty())
    }

    @Test fun scoreTestIsHonest() {
        fun t(l: List<PaperTrade>) = Learning.scoreTest(Learning.closed(l, emptySet())).second
        assertTrue(t(many(10, { 1.0 })).startsWith("Not proven"))
        assertTrue(t(many(30, { 1.0 }) + many(30, { -0.5 }, 65, from = 100)).contains("did better"))
        assertTrue(t(many(30, { -0.5 }) + many(30, { 0.5 }, 65, from = 100)).contains("NOT working"))
    }

    // ---------------- assistant ----------------
    @Test fun assistantOnlyUsesWhatItHas() {
        val none = AssistantFacts(null, st, emptyList(), emptyList(), emptyList(), false, ms)
        assertTrue(Assistant.answer("Why is Nifty bullish?", none).contains("do not have live market data"))
        assertTrue(Assistant.answer("Why was a trade rejected?", none).contains("No rejected setups"))
        assertTrue(Assistant.answer("What mistakes am I making?", none).contains("Only 0 finished"))
        val items = listOf(Fx.scan(INDICES[0], 84), Fx.scan(INDICES[1], 61, long = false))
        val b = BrainResult(ms, items, emptyMap(), RegimeRead("Bullish", "Up.", 1, ms), null, null, emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyList(), null)
        val f = none.copy(brain = b, live = true, rejects = listOf(Reject(ms * 1000, "ABC", "k", true, 75, 1.0, 1.0, 1.0, "Score 75 is low")))
        assertTrue(Assistant.answer("Why is Nifty bullish or bearish?", f).startsWith("Nifty 50 leans bullish"))
        assertTrue(Assistant.answer("why is bank nifty weak?", f).contains("Nifty Bank") || Assistant.answer("bank nifty?", f).contains("Nifty Bank"))
        assertTrue(Assistant.answer("Which sector is strong?", f).contains("not available"))
        assertTrue(Assistant.answer("Why was a trade rejected?", f).contains("Score 75 is low"))
        assertTrue(Assistant.answer("What is the market regime?", f).contains("Bullish. Up."))
        assertTrue(Assistant.answer("write a poem", f).startsWith("I can answer"))
        assertTrue(Assistant.answer("What is the best setup now?", f).contains("84 out of 100"))
    }
}
