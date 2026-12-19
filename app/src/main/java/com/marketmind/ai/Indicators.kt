package com.marketmind.ai

import java.time.DayOfWeek
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

object Indicators {

    /** Combine 1-minute candles into n-minute candles (buckets align to the clock; IST offset is a multiple of 15 min). */
    fun resample(c: List<Candle>, minutes: Int): List<Candle> {
        if (minutes <= 1 || c.isEmpty()) return c
        val size = minutes * 60_000L
        val out = ArrayList<Candle>()
        var key = Long.MIN_VALUE
        var t = 0L
        var o = 0.0
        var h = 0.0
        var l = 0.0
        var cl = 0.0
        var v = 0.0
        for (x in c) {
            val k = x.t / size
            if (k != key) {
                if (key != Long.MIN_VALUE) out.add(Candle(t, o, h, l, cl, v))
                key = k; t = k * size; o = x.o; h = x.h; l = x.l; cl = x.c; v = x.v
            } else {
                h = max(h, x.h); l = min(l, x.l); cl = x.c; v += x.v
            }
        }
        out.add(Candle(t, o, h, l, cl, v))
        return out
    }

    fun macdHist(closes: List<Double>): Double? {
        if (closes.size < 35) return null
        val e12 = Analysis.ema(closes, 12)
        val e26 = Analysis.ema(closes, 26)
        val macd = closes.indices.map { e12[it] - e26[it] }
        val signal = Analysis.ema(macd, 9)
        return macd.last() - signal.last()
    }

    /** Returns (middle, upper, lower). */
    fun bollinger(closes: List<Double>, n: Int = 20, k: Double = 2.0): Triple<Double, Double, Double>? {
        if (closes.size < n) return null
        val w = closes.takeLast(n)
        val mean = w.average()
        val sd = sqrt(w.map { (it - mean) * (it - mean) }.average())
        return Triple(mean, mean + k * sd, mean - k * sd)
    }

    /** Supertrend direction: true = uptrend (price above the line), false = downtrend, null = not enough data. */
    fun supertrendUp(c: List<Candle>, period: Int = 10, mult: Double = 3.0): Boolean? {
        if (c.size < period + 2) return null
        val tr = DoubleArray(c.size)
        for (i in c.indices) {
            tr[i] = if (i == 0) c[i].h - c[i].l
            else maxOf(c[i].h - c[i].l, abs(c[i].h - c[i - 1].c), abs(c[i].l - c[i - 1].c))
        }
        val atr = DoubleArray(c.size)
        var sum = 0.0
        for (i in 0 until period) sum += tr[i]
        atr[period - 1] = sum / period
        for (i in period until c.size) atr[i] = (atr[i - 1] * (period - 1) + tr[i]) / period
        var up = true
        var fu = 0.0
        var fl = 0.0
        var init = false
        for (i in period - 1 until c.size) {
            val mid = (c[i].h + c[i].l) / 2
            val bu = mid + mult * atr[i]
            val bl = mid - mult * atr[i]
            if (!init) {
                fu = bu; fl = bl; init = true
                up = c[i].c > mid
                continue
            }
            fu = if (bu < fu || c[i - 1].c > fu) bu else fu
            fl = if (bl > fl || c[i - 1].c < fl) bl else fl
            up = when {
                up && c[i].c < fl -> false
                !up && c[i].c > fu -> true
                else -> up
            }
        }
        return up
    }

    /** +1 up, -1 down, 0 sideways or not enough data (needs at least 4 candles). */
    fun trendOf(c: List<Candle>): Int {
        if (c.size < 4) return 0
        val closes = c.map { it.c }
        val e = Analysis.ema(closes, min(9, closes.size))
        val last = closes.last()
        val slope = e.last() - e[e.size - 3]
        return when {
            last > e.last() && slope > 0 -> 1
            last < e.last() && slope < 0 -> -1
            else -> 0
        }
    }

    fun regime(c: List<Candle>): Regime {
        if (c.size < 12) return Regime("Not enough data", 0.0, "Normal")
        val n = min(30, c.size - 1)
        val closes = c.takeLast(n + 1).map { it.c }
        val net = abs(closes.last() - closes.first())
        var path = 0.0
        for (i in 1 until closes.size) path += abs(closes[i] - closes[i - 1])
        val er = if (path == 0.0) 0.0 else net / path
        val up = closes.last() > closes.first()
        val trend = when {
            er >= 0.35 && up -> "Trending up"
            er >= 0.35 -> "Trending down"
            else -> "Sideways / choppy"
        }
        val recent = c.takeLast(10).map { it.h - it.l }.average()
        val before = if (c.size > 40) c.dropLast(10).takeLast(30).map { it.h - it.l }.average() else recent
        val ratio = if (before > 0) recent / before else 1.0
        val vol = when {
            ratio > 1.4 -> "High"
            ratio < 0.7 -> "Low"
            else -> "Normal"
        }
        return Regime(trend, er, vol)
    }

    /** Simple candlestick patterns on the last candles (pass 5-minute candles for less noise). */
    fun patterns(c: List<Candle>): List<PatternHit> {
        val out = ArrayList<PatternHit>()
        if (c.size < 2) return out
        val x = c.last()
        val p = c[c.size - 2]
        val range = x.h - x.l
        if (range <= 0) return out
        val body = abs(x.c - x.o)
        val upper = x.h - max(x.o, x.c)
        val lower = min(x.o, x.c) - x.l
        if (body <= 0.1 * range) out.add(PatternHit("Doji: indecision, wait for the next candle", null))
        if (body > 0 && lower >= 2 * body && upper <= body) out.add(PatternHit("Hammer: buyers rejected lower prices", true))
        if (body > 0 && upper >= 2 * body && lower <= body) out.add(PatternHit("Shooting star: sellers rejected higher prices", false))
        val pBear = p.c < p.o
        val pBull = p.c > p.o
        if (pBear && x.c > x.o && x.o <= p.c && x.c >= p.o) out.add(PatternHit("Bullish engulfing: buyers overpowered sellers", true))
        if (pBull && x.c < x.o && x.o >= p.c && x.c <= p.o) out.add(PatternHit("Bearish engulfing: sellers overpowered buyers", false))
        if (body >= 0.85 * range) out.add(PatternHit(if (x.c > x.o) "Strong bullish candle (little wick)" else "Strong bearish candle (little wick)", x.c > x.o))
        return out
    }

    fun pro(c: List<Candle>): Pro {
        val c5 = resample(c, 5)
        val c15 = resample(c, 15)
        val closes = c.map { it.c }
        val bb = bollinger(closes)
        val last = closes.lastOrNull() ?: 0.0
        val pos = bb?.let { if (it.second > it.third) (last - it.third) / (it.second - it.third) else 0.5 }
        return Pro(
            t1 = trendOf(c),
            t5 = trendOf(c5),
            t15 = trendOf(c15),
            regime = regime(c),
            macdHist = macdHist(closes),
            bbUpper = bb?.second,
            bbLower = bb?.third,
            bbPos = pos,
            supertrendUp = supertrendUp(c5.takeIf { it.size >= 12 } ?: c),
            patterns = patterns(c5),
        )
    }

    fun pivots(high: Double, low: Double, close: Double): Pivots {
        val pp = (high + low + close) / 3
        val bc = (high + low) / 2
        val tc = 2 * pp - bc
        val range = high - low
        return Pivots(
            prevHigh = high, prevLow = low, prevClose = close,
            pp = pp,
            r1 = 2 * pp - low, r2 = pp + range, r3 = high + 2 * (pp - low),
            s1 = 2 * pp - high, s2 = pp - range, s3 = low - 2 * (high - pp),
            bc = bc, tc = tc,
        )
    }

    /** IST trading-session guide. */
    fun session(now: ZonedDateTime): Session {
        if (now.dayOfWeek == DayOfWeek.SATURDAY || now.dayOfWeek == DayOfWeek.SUNDAY) {
            return Session("Market closed (weekend)", "Review your journal and plan Monday's watchlist.", 0)
        }
        val m = now.hour * 60 + now.minute
        return when {
            m < 9 * 60 + 15 -> Session("Pre-open", "Market opens at 9:15. Mark yesterday's levels and decide your max loss for the day.", 0)
            m < 9 * 60 + 30 -> Session("Opening volatility", "Let the first 15 minutes form the opening range. Do not rush in.", 0)
            m < 11 * 60 + 30 -> Session("Prime window", "Best trends and volume. Trade your A-grade setups only.", 2)
            m < 13 * 60 + 30 -> Session("Midday chop", "Volume dries up and moves fake out. Smaller size or sit out.", 1)
            m < 15 * 60 -> Session("Afternoon window", "Trends can resume. Watch for breaks of the day's range.", 2)
            m < 15 * 60 + 30 -> Session("Closing phase", "Avoid new trades. Square off intraday positions.", 0)
            else -> Session("Market closed", "Journal your trades while they are fresh.", 0)
        }
    }
}
