package com.marketmind.ai

import kotlinx.coroutines.delay
import java.io.IOException
import java.time.Instant

/** EXIT = prices that protect open trades, NORMAL = something on screen, SCAN = background analysis (gives way first). */
enum class Pri { EXIT, NORMAL, SCAN }

/** Keeps requests inside a provider's limits. Scans stop first, so prices for open trades can keep coming. */
class RequestGate(
    private val perSecond: Int,
    private val perMinute: Int,
    private val perDay: Int,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val times = ArrayDeque<Long>()
    private var day = ""
    private var used = 0
    private var pausedUntil = 0L
    /** Called with (day, used) after each request so the count survives an app restart. */
    var onCount: ((String, Int) -> Unit)? = null

    private fun dayOf(ms: Long) = Instant.ofEpochMilli(ms).atZone(IST).toLocalDate().toString()

    @Synchronized fun restore(savedDay: String, count: Int) {
        if (savedDay == dayOf(clock())) { day = savedDay; used = maxOf(used, count) }
    }

    @Synchronized fun usedToday(): Int = if (day == dayOf(clock())) used else 0
    fun dailyLimit() = perDay

    /** The provider said "too many requests": send nothing for a while. */
    @Synchronized fun pause(ms: Long) { pausedUntil = maxOf(pausedUntil, clock() + ms) }

    /** 0 = go now, more than 0 = wait that many ms, -1 = no budget left today for this priority. */
    @Synchronized fun tryTake(p: Pri): Long {
        val now = clock()
        val d = dayOf(now)
        if (d != day) { day = d; used = 0 }
        val dayCap = when (p) { Pri.EXIT -> perDay; Pri.NORMAL -> perDay * 96 / 100; Pri.SCAN -> perDay * 90 / 100 }
        if (used >= dayCap) return -1
        if (now < pausedUntil) return pausedUntil - now
        while (times.isNotEmpty() && now - times.first() >= 60_000) times.removeFirst()
        val minuteCap = if (p == Pri.EXIT) perMinute else perMinute - maxOf(3, perMinute / 10)
        if (times.size >= minuteCap) return 60_000 - (now - times.first()) + 5
        if (times.size >= perSecond) {
            val nth = times[times.size - perSecond]
            if (now - nth < 1_000) return 1_000 - (now - nth) + 5
        }
        times.addLast(now)
        used++
        onCount?.invoke(day, used)
        return 0
    }

    suspend fun take(p: Pri) {
        while (true) {
            val w = tryTake(p)
            if (w == 0L) return
            if (w < 0) throw IOException("Daily data limit reached (${usedToday()} of $perDay requests used). Analysis resumes tomorrow.")
            delay(w)
        }
    }

    /**
     * True when there is room for faster on-screen prices without starving the background plan
     * (about 11 requests a minute until the close).
     */
    fun roomForFastPrices(minutesLeft: Int): Boolean = usedToday() + 11 * minutesLeft < perDay * 90 / 100
}

object Gates {
    // FYERS Standard allows 5 a second, 50 a minute and 5,000 a day for data. Staying a little below is deliberate:
    // passing the minute limit more than three times in a day blocks access until the next day.
    val fyers = RequestGate(4, 45, 4900)
    val upstox = RequestGate(8, 60, 40_000)
    fun of(token: String) = if (Market.isFyers(token)) fyers else upstox
}
