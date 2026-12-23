package com.marketmind.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

fun scoreColor(total: Int) = when { total >= 80 -> Green; total >= 60 -> Amber; else -> TextDim }

/** The eight parts of a setup score, each with its reason. Missing data is shown as missing. */
@Composable
fun ScoreBreakdown(s: SetupScore) {
    s.groups.forEach { g ->
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(g.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(g.why, fontSize = 11.sp, color = if (g.available) TextDim else Amber)
            }
            Spacer(Modifier.width(8.dp))
            Text("${g.points}/${g.max}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (g.points * 10 >= g.max * 6) Green else if (g.points > 0) Amber else TextDim)
        }
    }
    s.blocks.forEach { Text("Not tradable: $it", fontSize = 12.sp, color = Red) }
    Hint("The score counts how many checks agree. It is not a chance of winning.")
}

@Composable
fun OutlookCard(state: UiState, onOpen: (Instrument) -> Unit) {
    val b = state.brain
    SectionCard("Market outlook", b?.let { "Based on index trend, India VIX, world markets and your watchlist" }) {
        if (b == null) {
            Hint(if (state.settings.token.isBlank()) "Connect FYERS or Upstox to see the live outlook." else "The outlook appears during market hours, 9:15 to 15:30. The first scan of the day takes one to two minutes, because requests are spaced out to stay inside your data limit.")
            return@SectionCard
        }
        val r = b.regime
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(r.name, Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = when (r.bias) { 1 -> Green; -1 -> Red; else -> Amber })
            b.marketScore?.let { Pill("Index score $it", scoreColor(it)) }
        }
        Text(r.explain, fontSize = 13.sp)
        b.problem?.let { Hint("Some data is missing: $it", Amber) }
        b.best?.let { i ->
            Spacer(Modifier.height(10.dp))
            Column(Modifier.fillMaxWidth().clickable { onOpen(i.inst) }) {
                Text("Best setup right now", fontSize = 11.sp, color = TextDim)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${if (i.long) "LONG" else "SHORT"} ${i.inst.symbol}", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    Pill("${i.setup!!.total} ${i.setup.label}", scoreColor(i.setup.total))
                }
                Text(
                    if (i.setup!!.total >= state.settings.minScore) i.setup.strategy else "Below your minimum of ${state.settings.minScore}, so the paper account will not trade it",
                    fontSize = 12.sp, color = TextDim,
                )
            }
        }
    }
}

@Composable
fun TopSetupsCard(state: UiState, onOpen: (Instrument) -> Unit) {
    val l = state.brain?.items?.filter { it.setup != null } ?: return
    if (l.isEmpty()) return
    SectionCard("Strongest setups", "Highest scores each way") {
        for ((name, long) in listOf("Bullish" to true, "Bearish" to false)) {
            Text(name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (long) Green else Red)
            val top = l.filter { it.long == long }.sortedByDescending { it.setup!!.total }.take(3)
            if (top.isEmpty()) Hint("None right now")
            top.forEach { i ->
                Row(Modifier.fillMaxWidth().clickable { onOpen(i.inst) }.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(i.inst.symbol, Modifier.weight(1f), fontSize = 14.sp)
                    Text(i.setup!!.strategy, fontSize = 11.sp, color = TextDim)
                    Spacer(Modifier.width(8.dp))
                    Text("${i.setup.total}", fontWeight = FontWeight.Bold, color = scoreColor(i.setup.total))
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
fun HeatmapCard(title: String, subtitle: String, cells: List<Pair<String, Double>>, empty: String) {
    SectionCard(title, subtitle) {
        if (cells.isEmpty()) Hint(empty)
        cells.sortedByDescending { it.second }.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { (n, pct) ->
                    val strength = (kotlin.math.abs(pct) / 2.5).coerceIn(0.12, 0.6).toFloat()
                    Column(Modifier.weight(1f).background(pnlColor(pct).copy(alpha = strength), RoundedCornerShape(10.dp)).padding(8.dp)) {
                        Text(n, fontSize = 11.sp, maxLines = 1)
                        Text("%+.2f%%".format(pct), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
fun AssistantCard(vm: TradeViewModel) {
    var q by remember { mutableStateOf("") }
    var a by remember { mutableStateOf("") }
    fun ask(t: String) { if (t.isNotBlank()) { q = t; a = vm.ask(t) } }
    SectionCard("Ask MarketMind", "Answers use only this app's own data") {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(Assistant.examples) { e -> Chip(e, false, { ask(e) }) }
        }
        OutlinedTextField(q, { q = it }, label = { Text("Your question") }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(6.dp))
        Button(onClick = { ask(q) }) { Text("Ask") }
        if (a.isNotEmpty()) { Spacer(Modifier.height(8.dp)); Text(a, fontSize = 13.sp) }
    }
}

@Composable
fun RejectsCard(l: List<Reject>) {
    val done = l.filter { it.outcome.startsWith("Would") }
    SectionCard("Setups the app said no to", "And what the price did next") {
        if (l.isEmpty()) { Hint("Near misses appear here while paper trading is on."); return@SectionCard }
        if (done.isNotEmpty()) {
            val hit = done.count { it.outcome.endsWith("target") }
            Text("$hit of ${done.size} would have reached the target before the stop.", fontSize = 13.sp)
            if (done.size < 30) Hint("Too few to judge the rules yet.", Amber)
        }
        l.takeLast(6).reversed().forEach { r ->
            Column(Modifier.padding(vertical = 4.dp)) {
                Text("${r.symbol} ${if (r.bullish) "long" else "short"}, score ${r.total}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(r.reason, fontSize = 12.sp, color = TextDim)
                Text(r.outcome.ifEmpty { "Still being followed" }, fontSize = 12.sp, color = if (r.outcome.endsWith("target")) Amber else TextDim)
            }
        }
    }
}

@Composable
fun LearningCards(state: UiState, vm: TradeViewModel) {
    var pick by remember { mutableIntStateOf(0) }
    val l = state.closed
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionCard("What is working", "All ${l.size} finished paper trades from both accounts, after costs") {
            if (l.isEmpty()) { Hint("Results appear after the first finished trade."); return@SectionCard }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(Learning.groupings.indices.toList()) { i -> Chip(Learning.groupings[i].first, pick == i, { pick = i }) }
            }
            Learning.by(l, Learning.groupings[pick].second).forEach { s ->
                Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                    Row {
                        Text(s.name, Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(signedMoney(s.net), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = pnlColor(s.net))
                    }
                    Text(
                        "${s.trades} trades, %.0f%% won, average win ${money(s.avgWin)}, average loss ${money(s.avgLoss)}, profit factor ${s.profitFactor?.let { "%.2f".format(it) } ?: "n/a"}".format(s.winRate),
                        fontSize = 11.sp, color = TextDim,
                    )
                    Text("Per trade ${signedMoney(s.expectancy)}, worst drop ${money(s.maxDrawdown)}, longest runs ${s.winStreak} wins and ${s.lossStreak} losses", fontSize = 11.sp, color = TextDim)
                    if (s.trades < Learning.MIN_TRADES) Hint("Fewer than ${Learning.MIN_TRADES} trades, so this may be luck.", Amber)
                }
            }
        }
        SectionCard("Does a higher score mean better trades?", "Average result as a multiple of the risk taken") {
            val (rows, text) = Learning.scoreTest(l)
            val top = rows.mapNotNull { it.avgR }.maxOfOrNull { kotlin.math.abs(it) }?.coerceAtLeast(0.1) ?: 1.0
            rows.forEach { s ->
                val r = s.avgR ?: 0.0
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(s.name, Modifier.width(74.dp), fontSize = 12.sp)
                    Box(Modifier.weight(1f)) { Box(Modifier.fillMaxWidth((kotlin.math.abs(r) / top).toFloat().coerceIn(0.02f, 1f)).height(12.dp).background(pnlColor(r), RoundedCornerShape(4.dp))) }
                    Text("%+.2f (${s.trades})".format(r), Modifier.width(80.dp).padding(start = 8.dp), fontSize = 12.sp)
                }
            }
            Text(text, fontSize = 13.sp)
        }
        SectionCard("Rule changes", "Nothing changes without your approval") {
            val p = Learning.proposals(l, state.settings)
            if (p.isEmpty()) Hint("No change is suggested. A strategy needs ${Learning.MIN_TRADES} trades plus ${Learning.MIN_CHECK} later ones, and must lose money in both groups.")
            p.forEach { x ->
                Text(x.text, fontSize = 13.sp)
                Button(onClick = { vm.setPaused(x.strategy, true) }) { Text("Pause it") }
            }
            state.settings.pausedStrategies.forEach { s ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Paused: $s", Modifier.weight(1f), fontSize = 13.sp)
                    TextButton(onClick = { vm.setPaused(s, false) }) { Text("Resume") }
                }
            }
            state.versions.takeLast(5).reversed().forEach { Hint("Version ${it.version}: ${it.what}") }
        }
    }
}
