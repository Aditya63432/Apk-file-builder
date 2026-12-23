package com.marketmind.ai

/** What the assistant is allowed to use. It never looks anything up elsewhere and never guesses. */
data class AssistantFacts(
    val brain: BrainResult?, val settings: Settings, val closed: List<ClosedTrade>, val open: List<PaperPos>, val rejects: List<Reject>,
    val live: Boolean, val nowMs: Long,
)

object Assistant {
    val examples = listOf(
        "Why is Nifty bullish or bearish?", "What is the market regime?", "Which sector is strong?", "What is the best setup now?",
        "Why was a trade rejected?", "Why did you take this trade?", "What mistakes am I making?", "Which strategy is weak?",
    )

    private const val NO_DATA = "I do not have live market data right now. Connect FYERS or Upstox in More > Settings and wait for a scan during market hours."

    private fun explain(i: ScanItem): String {
        val s = i.setup ?: return "${i.inst.name} has not been scored yet."
        val good = s.groups.filter { it.points * 2 >= it.max }.joinToString("\n") { "+ ${it.name} ${it.points}/${it.max}: ${it.why}" }
        val bad = s.groups.filter { it.points * 2 < it.max }.joinToString("\n") { "- ${it.name} ${it.points}/${it.max}: ${it.why}" }
        val view = if (i.tech.signal == "WAIT") "has no clear direction" else if (i.long) "leans bullish" else "leans bearish"
        return "${i.inst.name} $view. Its ${if (i.long) "bullish" else "bearish"} setup scores ${s.total} out of 100 (${s.label}).\n$good\n$bad" +
            (if (s.blocks.isEmpty()) "" else "\nNot tradable now: ${s.blocks.joinToString("; ")}.") + "\nThe score counts agreement between checks. It is not a chance of winning."
    }

    fun answer(question: String, f: AssistantFacts): String {
        val q = " " + question.lowercase().replace(Regex("[^a-z0-9& ]"), " ").replace(Regex("\\s+"), " ") + " "
        fun has(vararg w: String) = w.any { q.contains(it) }
        val b = f.brain
        val aliases = mapOf("BANKNIFTY" to listOf(" bank nifty ", " banknifty "), "NIFTY 50" to listOf(" nifty "), "SENSEX" to listOf(" sensex "))
        val named = b?.items?.let { l ->
            listOf("BANKNIFTY", "SENSEX", "NIFTY 50").firstOrNull { k -> aliases[k]!!.any { q.contains(it) } }?.let { k -> l.firstOrNull { it.inst.symbol == k } }
                ?: l.firstOrNull { q.contains(" ${it.inst.symbol.lowercase()} ") || q.contains(" ${it.inst.name.lowercase().substringBefore(' ')} ") }
        }
        val age = b?.let { (f.nowMs - it.at) / 60_000 } ?: 0
        val stamp = if (b != null && age >= 5) "This is from a scan $age minutes ago.\n" else ""

        return when {
            has("reject", "skip", "not trade", "no trade", "not take", "not taken", "didn t") -> {
                val l = f.rejects.filter { named == null || it.key == named.inst.key }.takeLast(4).reversed()
                if (l.isEmpty()) "No rejected setups are recorded yet. The app records setups that came close to your minimum score but were not traded."
                else l.joinToString("\n") { "${it.symbol} ${if (it.bullish) "long" else "short"}, score ${it.total}: ${it.reason}." + (if (it.outcome.isEmpty()) " Still being followed." else " ${it.outcome}.") }
            }
            has("why did", "select", "why this trade", "take this", "took", "open trade", "chose") -> {
                if (f.open.isEmpty()) "There are no open paper trades right now."
                else f.open.joinToString("\n\n") { p ->
                    "${p.label.ifBlank { p.symbol }} ${if (p.long) "bought" else "sold short"} at %.2f, stop %.2f, target %.2f. ".format(p.entry, p.stop, p.target) +
                        (if (p.total > 0) "Score ${p.total}, ${p.strategy.lowercase()}. " else "") + p.note.ifBlank { "It was taken before reasons were recorded." } + (if (p.invalidIf.isBlank()) "" else ". It is wrong if ${p.invalidIf}.")
                }
            }
            has("mistake", "history", "wrong", "losing", "lose ") -> mistakes(f.closed)
            has("strateg", "poor", "weak", "perform") && !has("sector") -> {
                val l = f.closed.filter { it.total > 0 }
                if (l.isEmpty()) "No finished paper trades with a score yet."
                else Learning.by(l) { it.strategy }.sortedBy { it.avgR ?: 0.0 }.joinToString("\n") {
                    "${it.name}: ${it.trades} trades, %.0f%% won, net ${signedMoney(it.net)}".format(it.winRate) + if (it.trades < Learning.MIN_TRADES) " (too few to judge)" else ""
                }
            }
            b == null || !f.live && b.items.isEmpty() -> NO_DATA
            has("sector") -> if (b.sectors.isEmpty()) "Sector prices are not available right now." else
                stamp + "Strongest: " + b.sectors.take(3).joinToString(", ") { "${it.first} %+.2f%%".format(it.second) } + ".\nWeakest: " + b.sectors.takeLast(3).reversed().joinToString(", ") { "${it.first} %+.2f%%".format(it.second) } + "."
            named != null -> stamp + explain(named)
            has("best", "opportunity", "buy", "setup", "trade now") -> b.best?.let { stamp + "The highest score is ${it.inst.name}.\n" + explain(it) + if (it.setup!!.total < f.settings.minScore) "\nThis is below your minimum of ${f.settings.minScore}, so the paper account will not trade it." else "" }
                ?: "Nothing can be traded right now. ${b.items.firstOrNull()?.setup?.blocks?.firstOrNull() ?: b.problem ?: "No fresh data"}."
            has("regime", "market", "outlook", "mood", "trend", "bullish", "bearish") -> stamp + "${b.regime.name}. ${b.regime.explain}"
            has("vix", "volatil", "fear") -> b.vix?.let { stamp + "India VIX is %.2f, %+.2f%% today. Above 22 the app gives very few points, because prices swing too widely.".format(it.ltp, it.changePct() ?: 0.0) } ?: "India VIX is not available right now."
            has("world", "global", "dow", "nasdaq") -> b.morning?.let { m -> m.headline + "\n" + m.cues.joinToString("\n") { "${it.name} %+.2f%%".format(it.changePct) } } ?: "World market data is not available right now."
            else -> "I can answer questions about the market, a stock on your watchlist, sectors, rejected setups and your paper trades. Try: \"${examples.first()}\""
        }
    }

    private fun mistakes(l: List<ClosedTrade>): String {
        if (l.size < 10) return "Only ${l.size} finished paper trades so far. At least 10 are needed to look for patterns, and 30 to trust them."
        val out = ArrayList<String>()
        for ((name, key) in Learning.groupings.filter { it.first in setOf("Time", "Market", "Type", "Strategy") }) {
            Learning.by(l, key).filter { it.trades >= 5 && it.net < 0 }.minByOrNull { it.net }?.let {
                out += "${name.lowercase().replaceFirstChar { c -> c.uppercase() }}: \"${it.name}\" lost the most, ${signedMoney(it.net)} over ${it.trades} trades."
            }
        }
        val s = Learning.stat("All", l)
        if (s.avgLoss > s.avgWin && s.avgWin > 0) out += "Average loss (${money(s.avgLoss)}) is bigger than the average win (${money(s.avgWin)})."
        if (s.lossStreak >= 4) out += "The longest losing run was ${s.lossStreak} trades."
        if (out.isEmpty()) return "No clear losing pattern in ${l.size} paper trades. Net result ${signedMoney(s.net)}."
        return out.joinToString("\n") + if (l.size < Learning.MIN_TRADES) "\nWith only ${l.size} trades, this may be chance." else ""
    }
}
