package com.marketmind.ai

import androidx.compose.ui.graphics.Color
import kotlin.math.abs

data class Pick(val item: ScanItem, val verdict: String, val note: String)

data class PosAdvice(val pos: Position, val ltp: Double?, val r: Double, val text: String, val color: Color)

data class Advice(
    val headline: String,
    val headlineColor: Color,
    val detail: String,
    val marketLine: String,
    val breadth: String,
    val picks: List<Pick>,
    val positions: List<PosAdvice>,
    val steps: List<String>,
    val cautions: List<String>,
    val optionIdea: String?,
)

/** Turns the scan results, your rules and your open trades into one plain-language game plan. Rule-based, not a prediction. */
object Advisor {
    fun build(state: UiState, disc: Discipline, ses: Session): Advice {
        val scan = state.scan
        val idx = scan.filter { it.inst.isIndex }
        val stocks = scan.filter { !it.inst.isIndex }
        val idxAvg: Double? = if (idx.isEmpty()) null else idx.map { it.tech.score }.average()
        val bias: Int? = when {
            idxAvg == null -> null
            idxAvg >= 35 -> 1
            idxAvg <= -35 -> -1
            else -> 0
        }
        val bull = stocks.count { it.tech.signal == "LONG BIAS" }
        val bear = stocks.count { it.tech.signal == "SHORT BIAS" }
        val rest = stocks.size - bull - bear

        val niftyRegime = scan.firstOrNull { it.inst.symbol == "NIFTY 50" }?.tech?.pro?.regime
        val marketLine = when (bias) {
            1 -> "The indices lean bullish (average score %.0f).".format(idxAvg ?: 0.0)
            -1 -> "The indices lean bearish (average score %.0f).".format(idxAvg ?: 0.0)
            0 -> "The indices are mixed or sideways (average score %.0f), so there is no clear market direction.".format(idxAvg ?: 0.0)
            else -> "No index data yet."
        } + (niftyRegime?.let { " Nifty is ${it.trend.lowercase()} with ${it.volatility.lowercase()} volatility." } ?: "")
        val breadth = if (stocks.isEmpty()) "" else "$bull of ${stocks.size} watchlist stocks lean bullish, $bear bearish, $rest neutral."

        // ---- candidate setups (stocks only; indices are traded through options) ----
        val picks = stocks
            .filter { it.tech.signal != "WAIT" && it.setup != null && it.setup.total >= state.settings.minScore - 15 && it.setup.blocks.all { b -> b.startsWith("Demo") } && it.qty > 0 }
            .map { c ->
                val aligned = when (bias) {
                    1 -> c.long
                    -1 -> !c.long
                    else -> true
                }
                val strong = c.setup!!.total >= state.settings.minScore
                val verdict = if (strong && aligned) "CONSIDER" else "WATCH"
                val note = when {
                    !aligned -> "This goes against the index trend, so the odds are lower."
                    !strong -> "Close to your minimum score of ${state.settings.minScore}, but not there yet." + (if (c.setup.missing.isEmpty()) "" else " No points for missing data: ${c.setup.missing.joinToString(", ").lowercase()}.")
                    else -> "Conditions line up well."
                }
                Pick(c, verdict, note)
            }
            .sortedWith(compareBy<Pick>({ it.verdict != "CONSIDER" }, { -(it.item.setup?.total ?: 0) }))
            .take(3)
        val consider = picks.filter { it.verdict == "CONSIDER" }

        // ---- open positions ----
        val positions = state.positions.map { p ->
            val ltp = state.quotes[p.key]?.ltp
            val r = ltp?.let { p.rNow(it) } ?: 0.0
            val s = scan.firstOrNull { it.inst.key == p.key }
            val flipped = s != null && ((p.long && s.tech.score <= -35) || (!p.long && s.tech.score >= 35))
            val weakening = s != null && ((p.long && s.tech.score < 0) || (!p.long && s.tech.score > 0))
            val stopHit = ltp != null && (if (p.long) ltp <= p.stop else ltp >= p.stop)
            val (text, color) = when {
                stopHit -> "Stop level reached. Exit as planned and do not move the stop." to Red
                ses.label == "Closing phase" -> "Closing phase: square off this intraday position before 15:20 unless you deliberately plan to hold it." to Amber
                flipped && r < 0 -> "The signal has turned against you while the trade is losing. Consider exiting early or tightening the stop. Do not add to it." to Red
                flipped -> "The signal has turned against you. Consider booking profit or trailing the stop tightly." to Amber
                r >= 2.0 -> "Up 2R or more. Trail the stop behind the 1-minute EMA 21 or the last swing and let it run." to Green
                r >= 1.0 -> "Up 1R. Book half and move the stop to breakeven." to Green
                weakening -> "Momentum is softening. Keep the stop in place and do not add." to Amber
                else -> "On plan. Hold while the stop is intact." to TextDim
            }
            PosAdvice(p, ltp, r, text, color)
        }

        // ---- headline ----
        val headline: String
        val headlineColor: Color
        val detail: String
        when {
            disc.blocked -> {
                headline = "STAND DOWN"
                headlineColor = Red
                detail = disc.reason ?: "Your own rules say stop for today."
            }
            ses.quality == 0 -> {
                headline = "WAIT"
                headlineColor = Amber
                detail = "${ses.label}. ${ses.advice}"
            }
            scan.isEmpty() -> {
                headline = "GATHERING DATA"
                headlineColor = TextDim
                detail = if (state.live || state.settings.token.isBlank()) "Scanning your watchlist. This takes about a minute." else "No analysis data yet. Check your FYERS or Upstox login and connection."
            }
            consider.isNotEmpty() -> {
                headline = "SELECTIVE: ${consider.size} SETUP${if (consider.size > 1) "S" else ""} TO REVIEW"
                headlineColor = Green
                detail = "Only trade what passes your checklist. Review the picks below and size each one by its stop."
            }
            else -> {
                headline = "NO CLEAR EDGE"
                headlineColor = Amber
                detail = "Nothing reaches your minimum score of ${state.settings.minScore} right now. Sitting out is a valid trade and protects your capital."
            }
        }

        // ---- next steps ----
        val steps = ArrayList<String>()
        if (positions.isNotEmpty()) steps += "Manage your open trades first (see below)."
        when {
            disc.blocked -> {
                steps += "Do not open new trades today."
                steps += "Write your journal entries while the day is fresh and note what triggered the stop."
            }
            ses.quality == 0 -> {
                steps += "No new entries now."
                steps += "Set price alerts at key levels and turn on background alerts so the app watches for you."
            }
            else -> {
                steps += "Rules are clear: ${disc.tradesToday} of ${disc.maxTrades} trades used today."
                steps += marketLine
                if (consider.isNotEmpty()) {
                    val top = consider.first().item
                    steps += "Open ${top.inst.symbol} in Analyze and confirm the chart and checklist."
                    steps += "If you still like it, use Track this trade for the size and stop, then place the order yourself in your broker app."
                } else {
                    steps += "Nothing reaches your minimum score. Wait, and keep background alerts on so the app tells you when one appears."
                }
            }
        }

        // ---- cautions ----
        val cautions = ArrayList<String>()
        if (ses.label == "Midday chop") cautions += "Midday moves often fake out. Use smaller size or sit out."
        if (niftyRegime?.volatility == "High") cautions += "Volatility is high. Widen stops and cut size."
        if (niftyRegime != null && niftyRegime.trend.startsWith("Sideways") && bias != 0) cautions += "Nifty is choppy, so trend signals fail more often than usual."
        val neg = state.news.count { it.tone == "Negative" }
        val pos = state.news.count { it.tone == "Positive" }
        if (state.news.size >= 8 && neg >= 2 * pos && neg >= 5) cautions += "Most market headlines are negative today. Check the News tab for a major event."
        if (state.news.size >= 8 && pos >= 2 * neg && pos >= 5) cautions += "Most headlines are positive. Avoid chasing a move that has already run."
        if (disc.lossStreak >= 2 && !disc.blocked) cautions += "You have ${disc.lossStreak} losses in a row. Slow down and trade smaller."
        if (!state.live && state.settings.token.isNotBlank()) cautions += "Live data is not connected right now. Do not rely on these numbers."
        if (state.settings.token.isBlank()) cautions += "Demo mode: these are simulated prices, not the real market."

        // ---- option idea ----
        var optionIdea: String? = null
        if (!disc.blocked && ses.quality >= 1 && bias != null && bias != 0) {
            val topIdx = idx.maxByOrNull { abs(it.tech.score) }
            if (topIdx != null && (topIdx.setup?.total ?: 0) >= state.settings.minScore - 10) {
                val side = if (bias == 1) "CALL (CE)" else "PUT (PE)"
                optionIdea = "${topIdx.inst.name} leans ${if (bias == 1) "bullish" else "bearish"}. If you trade options, the matching side is a $side near the money. " +
                    "Size it in the Options tab with a premium stop. Avoid buying options in the last hour or within a day of expiry unless you are experienced."
            }
        }

        return Advice(headline, headlineColor, detail, marketLine, breadth, picks, positions, steps, cautions, optionIdea)
    }
}
