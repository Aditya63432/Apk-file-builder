package com.marketmind.ai

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** level 3 = can move the whole market, 2 = notable, 1 = minor. */
data class MarketEvent(val date: LocalDate, val title: String, val detail: String, val level: Int, val approx: Boolean = false)

/**
 * Calendar of scheduled events that move Indian markets. Dates are rule-based or from published
 * schedules and should be verified on the official sites. Exchanges can shift expiry for holidays.
 */
object Events {
    // US Federal Reserve 2027 meeting end dates (decision day, US time). Verify on federalreserve.gov.
    private val fed2027 = listOf(
        LocalDate.of(2027, 1, 27), LocalDate.of(2027, 3, 17), LocalDate.of(2027, 4, 28),
        LocalDate.of(2027, 6, 16), LocalDate.of(2027, 7, 28), LocalDate.of(2027, 9, 22),
        LocalDate.of(2027, 10, 27), LocalDate.of(2027, 12, 8),
    )

    fun between(from: LocalDate, to: LocalDate): List<MarketEvent> {
        val out = ArrayList<MarketEvent>()
        var d = from
        while (!d.isAfter(to)) {
            // Nifty expiry is on Tuesdays (weekly); the last Tuesday of the month is the monthly expiry.
            if (d.dayOfWeek == DayOfWeek.TUESDAY) {
                val lastTue = d.with(TemporalAdjusters.lastInMonth(DayOfWeek.TUESDAY))
                if (d == lastTue) out += MarketEvent(d, "Monthly expiry (Nifty/Bank Nifty)", "Big option positions close today. Moves can be sharp and premiums decay fast. Avoid fresh option buys late in the day.", 2, true)
                else out += MarketEvent(d, "Weekly expiry", "Option premiums decay very fast today. Keep size small or skip.", 1, true)
            }
            // US jobs report: usually the first Friday, evening in India.
            if (d.dayOfWeek == DayOfWeek.FRIDAY && d.dayOfMonth <= 7)
                out += MarketEvent(d, "US jobs report (evening India time)", "Moves US rates and the dollar, which can swing Indian markets next morning.", 2, true)
            if (d.monthValue == 2 && d.dayOfMonth == 1)
                out += MarketEvent(d, "Union Budget (expected)", "One of the most volatile days of the year. Many traders stay out.", 3, true)
            if (d in fed2027)
                out += MarketEvent(d, "US Fed rate decision (late night India time)", "Result lands after Indian markets close. Expect a gap or volatility on the next morning.", 3)
            d = d.plusDays(1)
        }
        // Quarterly results seasons start.
        for (y in from.year..to.year) for ((m, q) in listOf(1 to "Q3", 4 to "Q4", 7 to "Q1", 10 to "Q2")) {
            val s = LocalDate.of(y, m, 10)
            if (!s.isBefore(from) && !s.isAfter(to))
                out += MarketEvent(s, "$q results season begins", "Big companies report over the next 4 to 5 weeks. Stocks can gap on results.", 1, true)
        }
        return out.sortedWith(compareBy({ it.date }, { -it.level }))
    }

    /** Events today or tomorrow that make fresh trades riskier. */
    fun nearRisk(today: LocalDate): List<MarketEvent> =
        between(today, today.plusDays(1)).filter { it.level >= 3 || (it.level == 2 && it.date == today && it.title.startsWith("Monthly")) }
}
