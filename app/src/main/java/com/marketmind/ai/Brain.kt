package com.marketmind.ai

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.math.abs

data class BrainResult(
    val at: Long, val items: List<ScanItem>, val quotes: Map<String, Quote>, val regime: RegimeRead, val vix: Quote?, val morning: Morning?,
    val chains: Map<String, OptChain>, val reads: Map<String, ChainRead>, val futs: Map<String, FutContract>, val futMoves: Map<String, Buildup>,
    val sectors: List<Pair<String, Double>>, val problem: String?,
) {
    val best: ScanItem? get() = items.filter { it.setup?.blocks?.isEmpty() == true }.maxByOrNull { it.setup!!.total }
    /** How strongly the indices lean, from 0 (no agreement) to 100. */
    val marketScore: Int? get() = items.filter { it.inst.isIndex }.mapNotNull { it.setup?.total }.takeIf { it.isNotEmpty() }?.average()?.toInt()
}

/**
 * Collects all data for one look at the market and scores every instrument. The screen and the background service call
 * this same function, so they always agree and never fetch the same data twice.
 */
object Brain {
    private val lock = Mutex()
    private var last: BrainResult? = null
    private var lastKey = ""
    private val morningCache = TimedCache<Morning>()
    private val newsCache = TimedCache<Pair<Long, List<NewsItem>>>()
    private val sectorCache = TimedCache<List<Pair<String, Double>>>()

    private suspend fun <T> tryOrNull(f: suspend () -> T): T? = try { f() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }

    suspend fun scan(st: Settings, watch: List<Instrument>, now: ZonedDateTime, maxAgeMs: Long = 55_000): BrainResult = lock.withLock {
        val key = st.token + watch.joinToString { it.key } + st.rr + st.minScore + st.fnoAccount
        last?.let { if (key == lastKey && System.currentTimeMillis() - it.at < maxAgeMs) return@withLock it }
        val today = now.toLocalDate()
        val token = st.token
        val all = INDICES + watch
        val contracts = tryOrNull { Contracts.ensure(today) }
        val futs = HashMap<String, FutContract>()
        if (Market.isFyers(token)) for (i in all) contracts?.future(Contracts.underlying(i), today)?.let { futs[i.key] = it }

        var problem: String? = null
        val quotes = HashMap<String, Quote>()
        try {
            quotes.putAll(Market.ltp(all.map { it.key } + VIX_KEY + INDICES.mapNotNull { futs[it.key]?.ticker }, token, 12_000))
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { problem = e.message }
        if (problem?.contains("invalid or expired") == true) {
            // Without a valid login every request would fail, so none are spent on it.
            val t = System.currentTimeMillis()
            return@withLock BrainResult(t, emptyList(), quotes, MarketRegime.read(emptyList(), null, null, t), null, null, chains = emptyMap(), reads = emptyMap(), futs = futs, futMoves = emptyMap(), sectors = emptyList(), problem = problem)
        }
        val morning = tryOrNull { morningCache.get("m", 30 * 60_000) { GlobalCues.fetch().also { require(it.cues.isNotEmpty()) } } }
        val news = tryOrNull { newsCache.get("n", 20 * 60_000) { System.currentTimeMillis() to (News.fetch() + (tryOrNull { News.fetch(News.WORLD_QUERY) } ?: emptyList())).distinctBy { it.title } } }
        val vix = quotes[VIX_KEY]
        val event = Events.nearRisk(today).firstOrNull()?.title
        val ses = Indicators.session(now)
        val neutral = Discipline(0, st.maxTrades, 0, st.maxLosses, 0.0, st.capital * st.dailyLossPct / 100, false, null)

        val chains = HashMap<String, OptChain>()
        val reads = HashMap<String, ChainRead>()
        val moves = HashMap<String, Buildup>()
        class Prep(val inst: Instrument, val tech: Tech, val candles: List<Candle>, val piv: Pivots?, val fut: List<Candle>?, val past: List<Candle>?)
        val preps = ArrayList<Prep>()

        suspend fun loadChain(i: Instrument) {
            tryOrNull { Market.bestChain(i.key, token, today, 5 * 60_000) }?.let { ch ->
                chains[i.key] = ch
                OptionsAnalytics.read(ch, i.symbol)?.let { reads[i.key] = it }
            }
        }
        fun input(p: Prep) = ScoreInput(
            p.inst, p.tech.score >= 0, p.tech, p.candles, quotes[p.inst.key], System.currentTimeMillis(), if (p.inst.isIndex) p.fut else p.candles, p.past, p.piv,
            reads[p.inst.key], moves[p.inst.key], vix, morning, news?.second, news?.first ?: 0L, event, ses.quality,
        )

        for (inst in all) {
            val candles = try {
                Market.intraday(inst.key, token, 1, if (inst.isIndex) 110_000 else 170_000, Pri.SCAN)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { problem = problem ?: "${inst.symbol}: ${e.message}"; continue }
            val tech = Analysis.analyze(candles) ?: continue
            val piv = tryOrNull { Market.daily(inst.key, token, today.minusDays(12), today).lastOrNull { java.time.Instant.ofEpochMilli(it.t).atZone(IST).toLocalDate().isBefore(today) } }
                ?.let { Indicators.pivots(it.h, it.l, it.c) }
            val futCandles = if (!inst.isIndex) null else futs[inst.key]?.let { f -> tryOrNull { Market.intraday(f.ticker, token, 1, 170_000, Pri.SCAN, oi = true) } }
            ScoreEngine.futuresBuildup(futCandles)?.let { moves[inst.key] = it }
            val volKey = if (inst.isIndex) futs[inst.key]?.ticker else inst.key
            val past = volKey?.let { tryOrNull { Market.past5(it, token, today) } }
            if (inst.isIndex) loadChain(inst)
            val p = Prep(inst, tech, candles, piv, futCandles, past)
            preps += p
            // Stock options are only looked up when they could decide the result, which saves requests.
            if (!inst.isIndex && contracts?.hasOptions(Contracts.underlying(inst)) == true && ScoreEngine.score(input(p)).total >= st.minScore - 15) loadChain(inst)
        }

        // Loading can take a while, so prices are refreshed before the final score.
        tryOrNull { Market.ltp(all.map { it.key } + VIX_KEY, token, 12_000) }?.let { quotes.putAll(it) }
        val items = preps.map { p ->
            val long = p.tech.score >= 0
            val plan = Analysis.buildPlan(p.tech, p.candles, quotes[p.inst.key]?.ltp ?: p.tech.last, long, st.rr, p.piv)
            val risk = Analysis.plan(st.capital, st.riskPct, plan.entry, plan.stop, st.rr, long)
            val checks = Analysis.checklist(p.tech, plan, if (p.inst.isIndex) 1 else risk.qty, ses, neutral)
            ScanItem(p.inst, p.tech, plan, long, risk.qty, risk.riskAmount, Analysis.grade(checks).first, checks, ScoreEngine.score(input(p)))
        }
        // Live prices for the futures and options that might be traded now.
        val near = items.filter { it.setup?.blocks?.isEmpty() == true && it.setup.total >= st.minScore }
        val extra = near.flatMap { i ->
            val spot = quotes[i.inst.key]?.ltp ?: i.tech.last
            listOfNotNull(futs[i.inst.key]?.ticker, chains[i.inst.key]?.strikes?.minByOrNull { abs(it.strike - spot) }?.let { if (i.long) it.callKey else it.putKey })
        }
        if (extra.isNotEmpty()) tryOrNull { Market.ltp((near.map { it.inst.key } + extra).distinct(), token, 5_000) }?.let { quotes.putAll(it) }

        val sectors = tryOrNull {
            sectorCache.get("s$today", 5 * 60_000) {
                val keys = Sectors.keys(token)
                val sq = if (keys.isEmpty()) emptyMap() else Market.ltp(keys.values.toList(), token, 60_000)
                keys.mapNotNull { (n, k) -> sq[k]?.changePct()?.let { n to it } }.sortedByDescending { it.second }
            }
        } ?: emptyList()

        val nowMs = System.currentTimeMillis()
        BrainResult(nowMs, items, quotes, MarketRegime.read(items, vix, morning, nowMs), vix, morning, chains, reads, futs, moves, sectors, problem).also { last = it; lastKey = key }
    }

    fun clear() { last = null; Market.clearCaches() }
}
