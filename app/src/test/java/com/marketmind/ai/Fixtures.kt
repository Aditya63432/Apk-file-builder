package com.marketmind.ai

import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.Random

object Fx {
    val day: LocalDate = LocalDate.of(2026, 12, 23) // a Wednesday
    fun at(h: Int, m: Int, d: LocalDate = day): ZonedDateTime = d.atTime(h, m).atZone(IST)
    fun ms(z: ZonedDateTime) = z.toInstant().toEpochMilli()

    /** One-minute candles from 9:15 that drift by [step] each minute. */
    fun candles(n: Int, start: Double = 1000.0, step: Double = 0.4, vol: Double = 1000.0, d: LocalDate = day, oiStep: Double = 0.0): List<Candle> {
        val r = Random(5)
        var p = start
        val t0 = ms(at(9, 15, d))
        return (0 until n).map { i ->
            val o = p
            p += step + r.nextGaussian() * 0.25
            Candle(t0 + i * 60_000L, o, maxOf(o, p) + 0.2, minOf(o, p) - 0.2, p, vol, if (oiStep == 0.0) 0.0 else 1_000_000 + i * oiStep)
        }
    }

    fun past(vol: Double = 5000.0): List<Candle> = (1..5).flatMap { k ->
        val t0 = ms(at(9, 15, day.minusDays(k.toLong())))
        (0 until 75).map { i -> Candle(t0 + i * 300_000L, 1000.0, 1001.0, 999.0, 1000.0, vol) }
    }

    val stock = Instrument("ABC", "Abc Ltd", "NSE_EQ|ABC")
    val nifty = INDICES[0]
    val pivots = Indicators.pivots(1005.0, 990.0, 1000.0)

    fun morning(now: Long, up: Boolean = true) = Morning(
        listOf("ES=F", "NQ=F", "YM=F", "^N225", "^HSI").map { Cue(it, it, 1.0, if (up) 1.0 else -1.0, "", now) } +
            listOf("BZ=F", "^TNX", "INR=X").map { Cue(it, it, 1.0, if (up) -1.0 else 1.0, "", now) }, 5, "", now,
    )

    fun news(tone: String) = (1..8).map { NewsItem("t$it", "", "", "", tone) }

    fun setup(total: Int, long: Boolean = true, blocks: List<String> = emptyList(), strategy: String = "Trend continuation") =
        SetupScore(total, ScoreEngine.label(total), long, emptyList(), blocks, strategy, 0L)

    fun scan(inst: Instrument, total: Int, long: Boolean = true, ltp: Double = 1000.0, dist: Double = 10.0, blocks: List<String> = emptyList(), strategy: String = "Trend continuation", techScore: Int = if (long) 60 else -60): ScanItem {
        val t = Analysis.analyze(candles(90, step = if (long) 0.4 else -0.4))!!.copy(score = techScore)
        val d = if (long) 1 else -1
        val plan = TradePlan(long, ltp, ltp - d * dist, ltp + d * dist, ltp + 2 * d * dist, dist, null, null, "", "")
        return ScanItem(inst, t, plan, long, 10, 100.0, "A", emptyList(), setup(total, long, blocks, strategy))
    }

    fun quote(ltp: Double, spread: Double = 0.05, now: Long = System.currentTimeMillis()) = Quote(ltp, ltp, now, ltp - spread / 2, ltp + spread / 2, 1000.0)

    fun chain(spot: Double, lot: Int, prem: Double = 150.0, bid: Double = prem - 0.2, ask: Double = prem + 0.2, vol: Double = 9999.0) = OptChain(
        "2026-12-29", spot, 1.2,
        (-2..2).map { k ->
            OptStrike(spot + k * 50, "C$k", "P$k", prem, prem, ask, ask, 0.5, -0.5, 14.0, 14.0, 1000.0, 1300.0, 50.0, 200.0, vol, vol, bid, bid)
        }, lot,
    )

    fun trade(pos: Long, pnl: Double, half: Boolean = false, closed: Long = pos, strategy: String = "S", total: Int = 85, risk: Double = 100.0, reason: String = "Target", version: Int = 2, acct: String = MAIN) =
        PaperTrade(pos * 10 + (if (half) 1 else 2), pos, "X", true, 1, 1.0, 1.0, ms(at(10, 0)), closed, pnl, 0.0, risk, reason, "A", 60, "EQ", "", strategy, "Bullish", total, version, 1.8, acct)
}
