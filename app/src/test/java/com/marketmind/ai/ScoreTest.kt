package com.marketmind.ai

import org.junit.Assert.*
import org.junit.Test

class ScoreTest {
    private val c = Fx.candles(120)
    private val now = c.last().t + 60_000
    private val tech = Analysis.analyze(c)!!

    private fun input(
        long: Boolean = true, inst: Instrument = Fx.stock, candles: List<Candle> = c, quote: Quote? = Quote(tech.last, 1000.0, now), vol: List<Candle>? = c,
        past: List<Candle>? = Fx.past(3000.0), piv: Pivots? = Fx.pivots, chain: ChainRead? = ChainRead("", 1000.0, 1.3, null, null, null, "", emptyList(), 0.1, 0.4, at = now),
        fut: Buildup? = Buildup.LONG_BUILDUP, vix: Quote? = Quote(13.0, 13.5, now), m: Morning? = Fx.morning(now), n: List<NewsItem>? = Fx.news("Positive"), at: Long = now,
    ) = ScoreInput(inst, long, Analysis.analyze(candles)!!, candles, quote, at, vol, past, piv, chain, fut, vix, m, n, now)

    @Test fun maximumIsExactlyOneHundred() {
        val s = ScoreEngine.score(input())
        assertEquals(100, s.groups.sumOf { it.max })
        assertEquals(listOf(20, 15, 15, 15, 10, 10, 10, 5), s.groups.map { it.max })
        assertTrue(s.groups.all { it.points in 0..it.max })
    }

    @Test fun strongAgreementScoresHighAndTheOppositeSideScoresLow() {
        val up = ScoreEngine.score(input()); val down = ScoreEngine.score(input(long = false))
        assertTrue("up ${up.total} ${up.groups}", up.total >= 80)
        assertTrue("down ${down.total}", down.total < 40)
        assertTrue(up.blocks.isEmpty())
    }

    @Test fun missingDataEarnsNothingAndIsNamed() {
        val s = ScoreEngine.score(input(vol = null, chain = null, vix = null, m = null, n = null, piv = null))
        assertEquals(listOf("Volume", "Options OI and PCR", "Support and resistance", "India VIX", "Global markets", "News"), s.missing)
        assertEquals(0, s.groups.filter { !it.available }.sumOf { it.points })
        assertTrue(s.total <= 35)
    }

    @Test fun indexWithoutVolumeCannotGetVolumePoints() {
        val s = ScoreEngine.score(input(inst = Fx.nifty, vol = Fx.candles(120, vol = 0.0)))
        assertEquals(0, s.groups.first { it.name == "Volume" }.points)
    }

    @Test fun oldPricesBlockTheTrade() {
        assertTrue(ScoreEngine.score(input(quote = Quote(1.0, 1.0, now - 61_000))).blocks.any { it.contains("60 seconds") })
        assertTrue(ScoreEngine.score(input(quote = null)).blocks.isNotEmpty())
        val late = now + 5 * 86_400_000L
        val s = ScoreEngine.score(input(at = late))
        assertTrue(s.blocks.any { it.contains("5 minutes old") })
        assertTrue(s.missing.containsAll(listOf("Volume", "Options OI and PCR", "India VIX", "Global markets", "News")))
    }

    @Test fun trendIndicatorsCannotAddUpPastTheirShare() {
        assertEquals(1.0, ScoreEngine.trend(tech.copy(ema9 = 2.0, ema21 = 1.0, pro = tech.pro.copy(t5 = 1, t15 = 1, supertrendUp = true))), 1e-9)
        val s = ScoreEngine.score(input(vol = null, chain = null, vix = null, m = null, n = null, piv = null))
        assertTrue(s.groups.first { it.name == "Market trend" }.points <= 20)
    }

    @Test fun buildupTypes() {
        assertEquals(Buildup.LONG_BUILDUP, ScoreEngine.buildup(1.0, 2.0)); assertEquals(Buildup.SHORT_COVERING, ScoreEngine.buildup(1.0, -2.0))
        assertEquals(Buildup.SHORT_BUILDUP, ScoreEngine.buildup(-1.0, 2.0)); assertEquals(Buildup.LONG_UNWINDING, ScoreEngine.buildup(-1.0, -2.0))
        assertNull(ScoreEngine.buildup(0.01, 5.0)); assertNull(ScoreEngine.buildup(1.0, 0.1))
        assertEquals(Buildup.LONG_BUILDUP, ScoreEngine.futuresBuildup(Fx.candles(60, oiStep = 500.0)))
        assertNull(ScoreEngine.futuresBuildup(Fx.candles(60)))
    }

    @Test fun relativeVolumeComparesTheSameTimeOfDay() {
        assertEquals(1.0, ScoreEngine.relativeVolume(c, Fx.past(5000.0))!!, 0.01)
        assertEquals(2.0, ScoreEngine.relativeVolume(c, Fx.past(2500.0))!!, 0.01)
        assertNull(ScoreEngine.relativeVolume(c, emptyList()))
    }

    @Test fun labels() = assertEquals(listOf("Exceptional", "Strong", "Moderate", "Weak", "No trade"), listOf(90, 80, 70, 60, 59).map(ScoreEngine::label))

    @Test fun checklistNoLongerPassesMissingData() {
        val i = Fx.candles(90, vol = 0.0); val t = Analysis.analyze(i)!!
        val ch = Analysis.checklist(t, Analysis.buildPlan(t, i, t.last, true, 2.0, null), 1, Session("x", "", 2), Discipline(0, 5, 0, 3, 0.0, 1.0, false, null))
        assertFalse(ch.first { it.label.contains("VWAP") }.ok); assertFalse(ch.first { it.label.contains("Volume") }.ok)
    }

    @Test fun worldScoreCountsLinkedMarketsOnce() {
        val m = Fx.morning(now)
        assertEquals(5, GlobalCues.score(m.cues, now)); assertEquals(1, GlobalCues.score(m.cues.take(3), now))
        assertEquals(0, GlobalCues.score(m.cues, now + 40 * 3600_000L)); assertEquals(0, GlobalCues.coverage(m.cues, now + 40 * 3600_000L))
    }

    @Test fun regimeNames() {
        fun items(step: Double) = INDICES.map { i -> val k = Fx.candles(120, step = step); val t = Analysis.analyze(k)!!; ScanItem(i, t.copy(rsi = 60.0.let { if (step > 0) it else 40.0 }), Analysis.buildPlan(t, k, t.last, true, 2.0, null), step > 0, 1, 1.0, "A", emptyList()) }
        assertEquals("Not enough data", MarketRegime.read(emptyList(), null, null, now).name)
        assertEquals("High volatility", MarketRegime.read(items(0.4), Quote(25.0, 24.0), null, now).name)
        assertTrue(MarketRegime.read(items(0.4), Quote(13.0, 13.0), null, now).bias == 1)
        assertTrue(MarketRegime.read(items(-0.4), Quote(13.0, 13.0), null, now).bias == -1)
        assertEquals("Sideways", MarketRegime.read(items(0.0), Quote(13.0, 13.0), null, now).name)
    }
}
